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
    grep -q "^iff:[[:space:]]*${'$'}{TUN_NAME}${'$'}" /proc/"${'$'}1"/fdinfo/* 2>/dev/null && return 0
    tr '\000' '\n' < "/proc/${'$'}1/cmdline" 2>/dev/null | grep -Fxq "${'$'}HEV_CFG"
}
for pid in ${'$'}(pidof libhevsockstun.so 2>/dev/null) ${'$'}(cat "${'$'}HEV_PIDFILE" 2>/dev/null); do
    case "${'$'}pid" in ""|*[!0-9]*) continue ;; esac
    owns_hev "${'$'}pid" || continue
    echo "ROOT_CLEANUP: retire HEV ${'$'}pid"
    kill "${'$'}pid" 2>/dev/null || true
    i=0; while owns_hev "${'$'}pid" && [ "${'$'}i" -lt 10 ]; do sleep 0.1; i=${'$'}((i+1)); done
    if owns_hev "${'$'}pid"; then kill -9 "${'$'}pid" 2>/dev/null || true; fi
    i=0; while owns_hev "${'$'}pid" && [ "${'$'}i" -lt 10 ]; do sleep 0.1; i=${'$'}((i+1)); done
    if owns_hev "${'$'}pid"; then cleanup_failed=1; fi
done
if [ "${'$'}cleanup_failed" -eq 0 ]; then rm -f "${'$'}HEV_PIDFILE"; fi
""".trimIndent())
    }

    /** Read each table once; remove only known chain definitions and their exact jumps. */
    fun removeOwnedFirewall(tun: String, ipv4Mangle: String, ipv6Blackhole: String,
                            dnsOut: String, tetherDns: String, tetherForward: String,
                            v6Forward: String, v6Prerouting: String): String = buildString {
        appendLine("""
read_owned_table() {
    snapshot=${' -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; exit 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    if command -v "${'$'}{fw}-restore" >/dev/null 2>&1; then
        {
            printf '%s\n' "*${'$'}table"
            while [ "${'$'}count" -gt 0 ]; do
                printf '%s\n' "-D ${'$'}parent -j ${'$'}chain"
                count=${'$'}((count-1))
            done
            printf '%s\n' "-F ${'$'}chain" "-X ${'$'}chain" COMMIT
        } | timeout -s TERM -k 1 3 "${'$'}{fw}-restore" --noflush -w 1 || exit 1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${' -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; return 1
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then return 1; fi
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
}(timeout -s TERM -k 1 3 "${' -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; cleanup_failed=1; snapshot=""; return 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    while [ "${'$'}count" -gt 0 ]; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
        count=${'$'}((count-1))
    done
    "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
    "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}1" -w 1 -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; cleanup_failed=1; snapshot=""; return 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    while [ "${'$'}count" -gt 0 ]; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
        count=${'$'}((count-1))
    done
    "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
    "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}(timeout -s TERM -k 1 3 "${' -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}(timeout -s TERM -k 1 3 "${' -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; cleanup_failed=1; snapshot=""; return 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    while [ "${'$'}count" -gt 0 ]; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
        count=${'$'}((count-1))
    done
    "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
    "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}1" -w 1 -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; cleanup_failed=1; snapshot=""; return 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    while [ "${'$'}count" -gt 0 ]; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
        count=${'$'}((count-1))
    done
    "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
    "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}fw" -w 1 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}(timeout -s TERM -k 1 3 "${' -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; cleanup_failed=1; snapshot=""; return 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    while [ "${'$'}count" -gt 0 ]; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
        count=${'$'}((count-1))
    done
    "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
    "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
}1" -w 1 -t "${'$'}2" -S 2>&1); rc=${'$'}?
    if [ "${'$'}rc" -ne 0 ]; then
        if [ "${'$'}1" = ip6tables ] && [ "${'$'}2" = nat ] && echo "${'$'}snapshot" | grep -qi "Table does not exist"; then snapshot=""; return 0; fi
        echo "ROOT_CLEANUP: cannot read ${'$'}1 ${'$'}2"; cleanup_failed=1; snapshot=""; return 1
    fi
}
remove_owned_chain() {
    fw="${'$'}1"; table="${'$'}2"; parent="${'$'}3"; chain="${'$'}4"
    if ! printf "%s\n" "${'$'}snapshot" | grep -Fxq -- "-N ${'$'}chain"; then return 0; fi
    count=${'$'}(printf "%s\n" "${'$'}snapshot" | grep -Fxc -- "-A ${'$'}parent -j ${'$'}chain")
    while [ "${'$'}count" -gt 0 ]; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}parent" -j "${'$'}chain" || { cleanup_failed=1; break; }
        count=${'$'}((count-1))
    done
    "${'$'}fw" -w 2 -t "${'$'}table" -F "${'$'}chain" || cleanup_failed=1
    "${'$'}fw" -w 2 -t "${'$'}table" -X "${'$'}chain" || cleanup_failed=1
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
    }

    /** Inspect the six firewall tables once; skip destructive no-op calls on a clean start. */
    fun inspect(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
check_clean() {
    clean=0
    for fw in iptables ip6tables; do
        for table in mangle filter nat; do
            rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
            if [ "${'$'}rc" -ne 0 ]; then
                if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
                echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table"; clean=1; continue
            fi
            if echo "${'$'}rules" | grep -Eq -- "^-N (${'$'}{OWNED_CHAINS})( |${'$'})|-j (${'$'}{OWNED_CHAINS})( |${'$'})|-o ${'$'}{TUN_NAME} .* -j TCPMSS"; then clean=1; fi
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
