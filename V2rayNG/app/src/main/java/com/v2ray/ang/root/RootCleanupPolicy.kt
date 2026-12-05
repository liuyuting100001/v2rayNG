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

    /** Verify actual jumps/routes, not merely that deletion commands were attempted. */
    fun verify(tun: String, table: String, chains: List<String>): String = buildString {
        appendLine("TUN_NAME=" + tun.toSingleQuotedYamlScalar())
        appendLine("ROUTE_TABLE=$table")
        appendLine("OWNED_CHAINS=" + chains.joinToString("|").toSingleQuotedYamlScalar())
        appendLine("""
for fw in iptables ip6tables; do
    for table in mangle filter nat; do
        rules=${'$'}("${'$'}fw" -w 2 -t "${'$'}table" -S 2>&1); rc=${'$'}?
        if [ "${'$'}rc" -ne 0 ]; then
            if [ "${'$'}fw" = ip6tables ] && [ "${'$'}table" = nat ] && echo "${'$'}rules" | grep -qi "Table does not exist"; then continue; fi
            echo "ROOT_CLEANUP: cannot verify ${'$'}fw ${'$'}table: ${'$'}rules"; cleanup_failed=1; continue
        fi
        if echo "${'$'}rules" | grep -E -- "-j (${'$'}{OWNED_CHAINS})( |${'$'})"; then cleanup_failed=1; fi
    done
done
for family in -4 -6; do
    rules=${'$'}(ip "${'$'}family" rule show) || cleanup_failed=1
    if echo "${'$'}rules" | grep -E "fwmark (0x0?1000000/0x0?1000000).* (lookup ${'$'}{ROUTE_TABLE}|unreachable)"; then cleanup_failed=1; fi
done
if ip link show dev "${'$'}TUN_NAME" 2>/dev/null | grep -Eq "<([^>]*,)?UP[,>]"; then cleanup_failed=1; fi
if [ "${'$'}cleanup_failed" -ne 0 ]; then echo "ROOT_CLEANUP: incomplete"; exit 1; fi
echo "ROOT_CLEANUP: verified"
""".trimIndent())
    }
}
