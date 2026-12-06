package com.v2ray.ang.root

/** Only retire HEV processes that own our TUN or current runtime config. */
internal object RootCleanupPolicy {
    fun retireHev(tun: String, configPath: String, pidFile: String): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("HEV_CFG=" + configPath.toSingleQuotedYamlScalar())
        appendLine("HEV_PIDFILE=" + pidFile.toSingleQuotedYamlScalar())
        appendLine("""
owns_hev() {
    exe=${'$'}(readlink "/proc/${'$'}1/exe" 2>/dev/null) || return 1
    case "${'$'}exe" in */libhevsockstun.so|*/libhevsockstun.so\ \(deleted\)) ;; *) return 1 ;; esac
    # The current config is cheap to verify even with thousands of open sockets.
    if tr '\000' '\n' 2>/dev/null < "/proc/${'$'}1/cmdline" | grep -Fxq "${'$'}HEV_CFG"; then return 0; fi
    grep -q "^iff:[[:space:]]*${'$'}{TUN_NAME}${'$'}" /proc/"${'$'}1"/fdinfo/* 2>/dev/null
}
# /proc stat field 22 identifies the process generation. After the final ')' the
# state is field 3 and starttime is the twentieth remaining field.
hev_identity() {
    IFS= read -r hev_stat 2>/dev/null < "/proc/${'$'}1/stat" || return 1
    set -- ${'$'}{hev_stat##*) }
    [ "${'$'}#" -ge 20 ] || return 1
    [ "${'$'}1" != Z ] && [ "${'$'}1" != X ] || return 1
    hev_start=${'$'}{20}
}
same_hev() {
    hev_identity "${'$'}1" && [ "${'$'}hev_start" = "${'$'}2" ]
}
hev_seen=" "
for pid in ${'$'}(cat "${'$'}HEV_PIDFILE" 2>/dev/null) ${'$'}(pidof libhevsockstun.so 2>/dev/null); do
    case "${'$'}pid" in ""|*[!0-9]*) continue ;; esac
    [ "${'$'}pid" -gt 1 ] || continue
    case "${'$'}hev_seen" in *" ${'$'}pid "*) continue ;; esac
    hev_seen="${'$'}hev_seen${'$'}pid "
    hev_identity "${'$'}pid" || continue
    generation="${'$'}hev_start"
    owns_hev "${'$'}pid" && same_hev "${'$'}pid" "${'$'}generation" || continue
    echo "ROOT_CLEANUP: retire HEV ${'$'}pid"
    kill "${'$'}pid" 2>/dev/null || true
    i=0
    while same_hev "${'$'}pid" "${'$'}generation" && [ "${'$'}i" -lt 10 ]; do
        sleep 0.02; i=${'$'}((i+1))
    done
    if same_hev "${'$'}pid" "${'$'}generation"; then
        kill -9 "${'$'}pid" 2>/dev/null || true
    fi
    i=0
    while same_hev "${'$'}pid" "${'$'}generation" && [ "${'$'}i" -lt 20 ]; do
        sleep 0.025; i=${'$'}((i+1))
    done
    if same_hev "${'$'}pid" "${'$'}generation"; then
        echo "ROOT_CLEANUP: HEV did not exit"
        cleanup_failed=1
    fi
done
if [ "${'$'}cleanup_failed" -eq 0 ]; then rm -f "${'$'}HEV_PIDFILE"; fi
""".trimIndent())
    }

    /** Read each table once; remove only known chain definitions and their exact jumps. */
    fun removeOwnedFirewall(tun: String, ipv4Mangle: String, ipv6Blackhole: String,
                            dnsOut: String, tetherDns: String, tetherForward: String,
                            v6Forward: String, v6Prerouting: String): String = buildString {
        appendLine("""
owned_batch=""
flush_owned_batch() {
    [ -n "${'$'}owned_batch" ] || return 0
    printf '*%s%s\nCOMMIT\n' "${'$'}batch_table" "${'$'}owned_batch" |
        timeout -s TERM -k 1 3 "${'$'}{batch_fw}-restore" --noflush -w 1 || exit 1
    owned_batch=""
}
read_owned_table() {
    flush_owned_batch
    batch_fw="${'$'}1"; batch_table="${'$'}2"
    echo "ROOT_STAGE: cleanup ${'$'}1 ${'$'}2"
    snapshot=${'$'}(timeout -s TERM -k 1 3 "${'$'}1" -w 1 -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; exit 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    # Exact whole-line match via shell builtins; absent chains need no grep process.
    case "
${'
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    if command -v "${'$'}{fw}-restore" >/dev/null 2>&1; then
        while [ "${'$'}count" -gt 0 ]; do
            owned_batch="${'$'}owned_batch
-D ${'$'}parent -j ${'$'}chain"
            count=${'$'}((count-1))
        done
        owned_batch="${'$'}owned_batch
-F ${'$'}chain
-X ${'$'}chain"
    else
        while [ "${'$'}count" -gt 0 ]; do
            "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
            count=${'$'}((count-1))
        done
        "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
        "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
    fi
}
""".trimIndent())
        for (fw in listOf("iptables", "ip6tables")) {
            appendLine("read_owned_table $fw mangle")
            appendLine("remove_owned_chain $fw mangle OUTPUT $ipv4Mangle")
            if (fw == "ip6tables") {
                appendLine("remove_owned_chain $fw mangle PREROUTING $v6Prerouting")
            } else {
                // The old sharing setup installed this exact MSS rule in the built-in chain.
                appendLine("i=0; if echo \"\$snapshot\" | grep -Eq -- '-o $tun .* -j TCPMSS'; then")
                appendLine("while [ \"\$i\" -lt 16 ] && iptables -w 2 -t mangle -C FORWARD -o $tun -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1350 2>/dev/null; do")
                appendLine("iptables -w 2 -t mangle -D FORWARD -o $tun -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1350 || { cleanup_failed=1; break; }; i=\$((i+1)); done; fi")
            }
            appendLine("remove_owned_chain $fw mangle POSTROUTING V2NG_EGRESS_OUT")
            appendLine("read_owned_table $fw filter")
            if (fw == "ip6tables") {
                appendLine("remove_owned_chain $fw filter OUTPUT $ipv6Blackhole")
                appendLine("remove_owned_chain $fw filter OUTPUT $dnsOut")
                appendLine("remove_owned_chain $fw filter FORWARD $v6Forward")
            } else {
                appendLine("remove_owned_chain $fw filter FORWARD $tetherForward")
            }
            appendLine("remove_owned_chain $fw filter OUTPUT V2NG_EGRESS_OUT")
            appendLine("remove_owned_chain $fw filter OUTPUT V2NG_PRIVACY_OUT")
            appendLine("read_owned_table $fw nat")
            appendLine("remove_owned_chain $fw nat OUTPUT $dnsOut")
            if (fw == "iptables") appendLine("remove_owned_chain $fw nat PREROUTING $tetherDns")
        }
        appendLine("flush_owned_batch")
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
verify_saved_tables() {
    save_cmd="${'$'}1-save"
    command -v "${'$'}save_cmd" >/dev/null 2>&1 || return 2
    # Avoid reading a different xtables backend from the one used to install rules.
    fw_path=${'$'}(command -v "${'$'}1") || return 2
    save_path=${'$'}(command -v "${'$'}save_cmd") || return 2
    fw_real=${'$'}(readlink -f "${'$'}fw_path") || return 2
    save_real=${'$'}(readlink -f "${'$'}save_path") || return 2
    [ -n "${'$'}fw_real" ] && [ "${'$'}fw_real" = "${'$'}save_real" ] || return 2
    saved=${'$'}(timeout -s TERM -k 1 3 "${'$'}save_cmd" 2>/dev/null) || return 2
    # A missing or incomplete table is not evidence of a clean firewall.
    printf '%s\n' "${'$'}saved" | awk '
        /^\*/ { if (table != "") bad=1; table=substr(${'$'}0,2); next }
        /^COMMIT$/ { if (table == "") bad=1; else seen[table]++; table=""; next }
        END { if (bad || table != "" || seen["mangle"] != 1 || seen["filter"] != 1 || seen["nat"] != 1) exit 1 }
    ' || return 2
    printf '%s\n' "${'$'}saved" | grep -Eq -- "^:(${'$'}{OWNED_CHAINS})( |${'$'})|^-A (${'$'}{OWNED_CHAINS})( |${'$'})|-(j|g) (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"
    case "${'$'}?" in 0) return 1 ;; 1) return 0 ;; *) return 2 ;; esac
}
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        verify_saved_tables "${'$'}fw"; saved_rc=${'$'}?
        case "${'$'}saved_rc" in 0) continue ;; 1) return 1 ;; esac
        for table in mangle filter nat; do
            echo "ROOT_STAGE: inspect ${'$'}fw ${'$'}table"
            rules=${'$'}(timeout -s TERM -k 1 3 "${'$'}fw" -w 1 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; return 1
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-(j|g) (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then return 1; fi
        done
    done
    for family in -4 -6; do
        rules=${'$'}(ip "${'$'}family" rule show 2>&1) || { clean=1; continue; }
        if echo "${'$'}rules" | grep -Eq "lookup ${'$'}{ROUTE_TABLE}( |${'$'})|^1001:.*fwmark 0x0?1000000/0x0?1000000.*unreachable|^50(00|10|20|25|26|27|30|40|50):.*(goto 6000|iif ${'$'}{TUN_NAME}|lookup ${'$'}{ROUTE_TABLE}|to (10\.0\.0\.0/8|172\.16\.0\.0/12|192\.168\.0\.0/16) lookup main)|^6000:.* nop"; then clean=1; fi
        routes=${'$'}(ip "${'$'}family" route show table "${'$'}ROUTE_TABLE" 2>&1); rc=${'$'}?
        if [ "${'$'}rc" -eq 0 ]; then [ -z "${'$'}routes" ] || clean=1
        elif ! echo "${'$'}routes" | grep -qi "FIB table does not exist"; then clean=1; fi
    done
    if ip link show dev "${'$'}TUN_NAME" 2>/dev/null | grep -Eq "<([^>]*,)?UP[,>]"; then clean=1; fi
    return "${'$'}clean"
}
""".trimIndent())
    }

    fun verify(tun: String, table: String, chains: List<String>): String = buildString {
        append(inspect(tun, table, chains))
        appendLine("if ! check_clean; then cleanup_failed=1; fi")
        appendLine("if [ \"\$cleanup_failed\" -ne 0 ]; then echo 'ROOT_CLEANUP: incomplete'; exit 1; fi")
        appendLine("echo 'ROOT_CLEANUP: verified'")
    }
}
}snapshot
" in
        *"
-N ${'
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    if command -v "${'$'}{fw}-restore" >/dev/null 2>&1; then
        while [ "${'$'}count" -gt 0 ]; do
            owned_batch="${'$'}owned_batch
-D ${'$'}parent -j ${'$'}chain"
            count=${'$'}((count-1))
        done
        owned_batch="${'$'}owned_batch
-F ${'$'}chain
-X ${'$'}chain"
    else
        while [ "${'$'}count" -gt 0 ]; do
            "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
            count=${'$'}((count-1))
        done
        "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
        "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
    fi
}
""".trimIndent())
        for (fw in listOf("iptables", "ip6tables")) {
            appendLine("read_owned_table $fw mangle")
            appendLine("remove_owned_chain $fw mangle OUTPUT $ipv4Mangle")
            if (fw == "ip6tables") {
                appendLine("remove_owned_chain $fw mangle PREROUTING $v6Prerouting")
            } else {
                // The old sharing setup installed this exact MSS rule in the built-in chain.
                appendLine("i=0; if echo \"\$snapshot\" | grep -Eq -- '-o $tun .* -j TCPMSS'; then")
                appendLine("while [ \"\$i\" -lt 16 ] && iptables -w 2 -t mangle -C FORWARD -o $tun -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1350 2>/dev/null; do")
                appendLine("iptables -w 2 -t mangle -D FORWARD -o $tun -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1350 || { cleanup_failed=1; break; }; i=\$((i+1)); done; fi")
            }
            appendLine("remove_owned_chain $fw mangle POSTROUTING V2NG_EGRESS_OUT")
            appendLine("read_owned_table $fw filter")
            if (fw == "ip6tables") {
                appendLine("remove_owned_chain $fw filter OUTPUT $ipv6Blackhole")
                appendLine("remove_owned_chain $fw filter OUTPUT $dnsOut")
                appendLine("remove_owned_chain $fw filter FORWARD $v6Forward")
            } else {
                appendLine("remove_owned_chain $fw filter FORWARD $tetherForward")
            }
            appendLine("remove_owned_chain $fw filter OUTPUT V2NG_EGRESS_OUT")
            appendLine("remove_owned_chain $fw filter OUTPUT V2NG_PRIVACY_OUT")
            appendLine("read_owned_table $fw nat")
            appendLine("remove_owned_chain $fw nat OUTPUT $dnsOut")
            if (fw == "iptables") appendLine("remove_owned_chain $fw nat PREROUTING $tetherDns")
        }
        appendLine("flush_owned_batch")
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
verify_saved_tables() {
    save_cmd="${'$'}1-save"
    command -v "${'$'}save_cmd" >/dev/null 2>&1 || return 2
    # Avoid reading a different xtables backend from the one used to install rules.
    fw_path=${'$'}(command -v "${'$'}1") || return 2
    save_path=${'$'}(command -v "${'$'}save_cmd") || return 2
    fw_real=${'$'}(readlink -f "${'$'}fw_path") || return 2
    save_real=${'$'}(readlink -f "${'$'}save_path") || return 2
    [ -n "${'$'}fw_real" ] && [ "${'$'}fw_real" = "${'$'}save_real" ] || return 2
    saved=${'$'}(timeout -s TERM -k 1 3 "${'$'}save_cmd" 2>/dev/null) || return 2
    # A missing or incomplete table is not evidence of a clean firewall.
    printf '%s\n' "${'$'}saved" | awk '
        /^\*/ { if (table != "") bad=1; table=substr(${'$'}0,2); next }
        /^COMMIT$/ { if (table == "") bad=1; else seen[table]++; table=""; next }
        END { if (bad || table != "" || seen["mangle"] != 1 || seen["filter"] != 1 || seen["nat"] != 1) exit 1 }
    ' || return 2
    printf '%s\n' "${'$'}saved" | grep -Eq -- "^:(${'$'}{OWNED_CHAINS})( |${'$'})|^-A (${'$'}{OWNED_CHAINS})( |${'$'})|-(j|g) (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"
    case "${'$'}?" in 0) return 1 ;; 1) return 0 ;; *) return 2 ;; esac
}
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        verify_saved_tables "${'$'}fw"; saved_rc=${'$'}?
        case "${'$'}saved_rc" in 0) continue ;; 1) return 1 ;; esac
        for table in mangle filter nat; do
            echo "ROOT_STAGE: inspect ${'$'}fw ${'$'}table"
            rules=${'$'}(timeout -s TERM -k 1 3 "${'$'}fw" -w 1 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; return 1
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-(j|g) (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then return 1; fi
        done
    done
    for family in -4 -6; do
        rules=${'$'}(ip "${'$'}family" rule show 2>&1) || { clean=1; continue; }
        if echo "${'$'}rules" | grep -Eq "lookup ${'$'}{ROUTE_TABLE}( |${'$'})|^1001:.*fwmark 0x0?1000000/0x0?1000000.*unreachable|^50(00|10|20|25|26|27|30|40|50):.*(goto 6000|iif ${'$'}{TUN_NAME}|lookup ${'$'}{ROUTE_TABLE}|to (10\.0\.0\.0/8|172\.16\.0\.0/12|192\.168\.0\.0/16) lookup main)|^6000:.* nop"; then clean=1; fi
        routes=${'$'}(ip "${'$'}family" route show table "${'$'}ROUTE_TABLE" 2>&1); rc=${'$'}?
        if [ "${'$'}rc" -eq 0 ]; then [ -z "${'$'}routes" ] || clean=1
        elif ! echo "${'$'}routes" | grep -qi "FIB table does not exist"; then clean=1; fi
    done
    if ip link show dev "${'$'}TUN_NAME" 2>/dev/null | grep -Eq "<([^>]*,)?UP[,>]"; then clean=1; fi
    return "${'$'}clean"
}
""".trimIndent())
    }

    fun verify(tun: String, table: String, chains: List<String>): String = buildString {
        append(inspect(tun, table, chains))
        appendLine("if ! check_clean; then cleanup_failed=1; fi")
        appendLine("if [ \"\$cleanup_failed\" -ne 0 ]; then echo 'ROOT_CLEANUP: incomplete'; exit 1; fi")
        appendLine("echo 'ROOT_CLEANUP: verified'")
    }
}
}chain
"*) ;;
        *) return 0 ;;
    esac
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    if command -v "${'$'}{fw}-restore" >/dev/null 2>&1; then
        while [ "${'$'}count" -gt 0 ]; do
            owned_batch="${'$'}owned_batch
-D ${'$'}parent -j ${'$'}chain"
            count=${'$'}((count-1))
        done
        owned_batch="${'$'}owned_batch
-F ${'$'}chain
-X ${'$'}chain"
    else
        while [ "${'$'}count" -gt 0 ]; do
            "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
            count=${'$'}((count-1))
        done
        "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
        "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
    fi
}
""".trimIndent())
        for (fw in listOf("iptables", "ip6tables")) {
            appendLine("read_owned_table $fw mangle")
            appendLine("remove_owned_chain $fw mangle OUTPUT $ipv4Mangle")
            if (fw == "ip6tables") {
                appendLine("remove_owned_chain $fw mangle PREROUTING $v6Prerouting")
            } else {
                // The old sharing setup installed this exact MSS rule in the built-in chain.
                appendLine("i=0; if echo \"\$snapshot\" | grep -Eq -- '-o $tun .* -j TCPMSS'; then")
                appendLine("while [ \"\$i\" -lt 16 ] && iptables -w 2 -t mangle -C FORWARD -o $tun -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1350 2>/dev/null; do")
                appendLine("iptables -w 2 -t mangle -D FORWARD -o $tun -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1350 || { cleanup_failed=1; break; }; i=\$((i+1)); done; fi")
            }
            appendLine("remove_owned_chain $fw mangle POSTROUTING V2NG_EGRESS_OUT")
            appendLine("read_owned_table $fw filter")
            if (fw == "ip6tables") {
                appendLine("remove_owned_chain $fw filter OUTPUT $ipv6Blackhole")
                appendLine("remove_owned_chain $fw filter OUTPUT $dnsOut")
                appendLine("remove_owned_chain $fw filter FORWARD $v6Forward")
            } else {
                appendLine("remove_owned_chain $fw filter FORWARD $tetherForward")
            }
            appendLine("remove_owned_chain $fw filter OUTPUT V2NG_EGRESS_OUT")
            appendLine("remove_owned_chain $fw filter OUTPUT V2NG_PRIVACY_OUT")
            appendLine("read_owned_table $fw nat")
            appendLine("remove_owned_chain $fw nat OUTPUT $dnsOut")
            if (fw == "iptables") appendLine("remove_owned_chain $fw nat PREROUTING $tetherDns")
        }
        appendLine("flush_owned_batch")
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
verify_saved_tables() {
    save_cmd="${'$'}1-save"
    command -v "${'$'}save_cmd" >/dev/null 2>&1 || return 2
    # Avoid reading a different xtables backend from the one used to install rules.
    fw_path=${'$'}(command -v "${'$'}1") || return 2
    save_path=${'$'}(command -v "${'$'}save_cmd") || return 2
    fw_real=${'$'}(readlink -f "${'$'}fw_path") || return 2
    save_real=${'$'}(readlink -f "${'$'}save_path") || return 2
    [ -n "${'$'}fw_real" ] && [ "${'$'}fw_real" = "${'$'}save_real" ] || return 2
    saved=${'$'}(timeout -s TERM -k 1 3 "${'$'}save_cmd" 2>/dev/null) || return 2
    # A missing or incomplete table is not evidence of a clean firewall.
    printf '%s\n' "${'$'}saved" | awk '
        /^\*/ { if (table != "") bad=1; table=substr(${'$'}0,2); next }
        /^COMMIT$/ { if (table == "") bad=1; else seen[table]++; table=""; next }
        END { if (bad || table != "" || seen["mangle"] != 1 || seen["filter"] != 1 || seen["nat"] != 1) exit 1 }
    ' || return 2
    printf '%s\n' "${'$'}saved" | grep -Eq -- "^:(${'$'}{OWNED_CHAINS})( |${'$'})|^-A (${'$'}{OWNED_CHAINS})( |${'$'})|-(j|g) (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"
    case "${'$'}?" in 0) return 1 ;; 1) return 0 ;; *) return 2 ;; esac
}
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        verify_saved_tables "${'$'}fw"; saved_rc=${'$'}?
        case "${'$'}saved_rc" in 0) continue ;; 1) return 1 ;; esac
        for table in mangle filter nat; do
            echo "ROOT_STAGE: inspect ${'$'}fw ${'$'}table"
            rules=${'$'}(timeout -s TERM -k 1 3 "${'$'}fw" -w 1 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; return 1
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-(j|g) (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then return 1; fi
        done
    done
    for family in -4 -6; do
        rules=${'$'}(ip "${'$'}family" rule show 2>&1) || { clean=1; continue; }
        if echo "${'$'}rules" | grep -Eq "lookup ${'$'}{ROUTE_TABLE}( |${'$'})|^1001:.*fwmark 0x0?1000000/0x0?1000000.*unreachable|^50(00|10|20|25|26|27|30|40|50):.*(goto 6000|iif ${'$'}{TUN_NAME}|lookup ${'$'}{ROUTE_TABLE}|to (10\.0\.0\.0/8|172\.16\.0\.0/12|192\.168\.0\.0/16) lookup main)|^6000:.* nop"; then clean=1; fi
        routes=${'$'}(ip "${'$'}family" route show table "${'$'}ROUTE_TABLE" 2>&1); rc=${'$'}?
        if [ "${'$'}rc" -eq 0 ]; then [ -z "${'$'}routes" ] || clean=1
        elif ! echo "${'$'}routes" | grep -qi "FIB table does not exist"; then clean=1; fi
    done
    if ip link show dev "${'$'}TUN_NAME" 2>/dev/null | grep -Eq "<([^>]*,)?UP[,>]"; then clean=1; fi
    return "${'$'}clean"
}
""".trimIndent())
    }

    fun verify(tun: String, table: String, chains: List<String>): String = buildString {
        append(inspect(tun, table, chains))
        appendLine("if ! check_clean; then cleanup_failed=1; fi")
        appendLine("if [ \"\$cleanup_failed\" -ne 0 ]; then echo 'ROOT_CLEANUP: incomplete'; exit 1; fi")
        appendLine("echo 'ROOT_CLEANUP: verified'")
    }
}
