package com.openakorn.app

/** Manual-derived possible causes for read-only controller message labels. */
internal object ControllerMessageHelp {
    fun resourceId(code: String?): Int? = when (code) {
        "ErH" -> R.string.controller_message_erh_help
        "ErP" -> R.string.controller_message_erp_help
        "ErF" -> R.string.controller_message_erf_help
        else -> null
    }
}
