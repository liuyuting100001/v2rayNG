package com.v2ray.ang.root

/** Upgrade cleanup only: the standalone application firewall has been retired. */
internal object RootAppFirewall {
    private const val CHAIN = "V2NG_PRIVACY_OUT"

    fun teardown(): String = buildString {
        for (cmd in listOf("iptables", "ip6tables")) {
            appendLine("while $cmd -t filter -C OUTPUT -j $CHAIN 2>/dev/null; do $cmd -t filter -D OUTPUT -j $CHAIN || exit 1; done")
            appendLine("$cmd -t filter -F $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t filter -X $CHAIN 2>/dev/null || true")
        }
    }
}
