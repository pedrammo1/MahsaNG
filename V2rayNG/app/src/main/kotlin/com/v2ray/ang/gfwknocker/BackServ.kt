package com.v2ray.ang.gfwknocker

import android.app.Service
import android.content.Context

/**
 * Self-contained TLS/HTTPS fragmentor service wrapper.
 */
class backServ(
    private val ctx: Context? = null,
    private val svc: Service? = null,
    targetIp: String = "",
    targetPort: Int = 443,
    nfrag: Int = 10,
    sleepfrag: Double = 0.01,
    isYoutube: Boolean = false
) {
    private var doHService: DoH_over_Fragment? = null
    private var httpsServ: HTTPS_Fragmentor? = null
    private var tlsServ: TLS_Fragmentor? = null

    init {
        if (targetIp.isNotBlank()) {
            tlsServ = TLS_Fragmentor(
                "127.0.0.1", 2500,
                targetIp, targetPort, true,
                nfrag, sleepfrag
            )
        }
        if (isYoutube && targetIp.isNotBlank()) {
            doHService = DoH_over_Fragment(
                "cloudflare", targetIp, 443,
                true, nfrag, sleepfrag,
                mutableMapOf()
            )
            httpsServ = HTTPS_Fragmentor(
                "127.0.0.1", 4500,
                "", -1,
                doHService, true,
                nfrag, sleepfrag
            )
        }
    }

    fun start_HTTPS_service() {
        httpsServ?.start()
    }

    fun stop_HTTPS_service() {
        httpsServ?.safely_stop_server()
        doHService?.safely_stop_DoH()
    }

    fun start_TLS_service() {
        tlsServ?.start()
    }

    fun stop_TLS_service() {
        tlsServ?.safely_stop_server()
    }
}
