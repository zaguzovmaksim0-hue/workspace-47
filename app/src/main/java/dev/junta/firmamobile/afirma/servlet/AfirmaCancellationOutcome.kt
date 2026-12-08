package dev.junta.firmamobile.afirma.servlet

internal class AfirmaCancellationOutcome {
    private var authorized: Boolean = false

    @Volatile
    var result: AfirmaConsentProblem? = null
        private set

    @Synchronized
    fun markAuthorized(): Boolean {
        if (result != null) return false
        authorized = true
        return true
    }

    @Synchronized
    fun complete(delivery: AfirmaDeliveryResult): AfirmaConsentProblem {
        result?.let { return it }
        val outcome = if (!authorized) AfirmaConsentProblem.CANCEL_NOT_SENT else when (delivery) {
            AfirmaDeliveryResult.ACKNOWLEDGED -> AfirmaConsentProblem.CANCEL_ACKNOWLEDGED
            AfirmaDeliveryResult.HANDED_TO_PAGE -> AfirmaConsentProblem.CANCEL_HANDED_TO_PAGE
            AfirmaDeliveryResult.REJECTED -> AfirmaConsentProblem.CANCEL_REJECTED
            AfirmaDeliveryResult.NOT_SENT -> AfirmaConsentProblem.CANCEL_NOT_SENT
            AfirmaDeliveryResult.UNCERTAIN -> AfirmaConsentProblem.CANCEL_UNCERTAIN
        }
        result = outcome
        return outcome
    }

    @Synchronized
    fun interrupt(): AfirmaConsentProblem {
        result?.let { return it }
        val outcome = if (authorized) AfirmaConsentProblem.CANCEL_UNCERTAIN
            else AfirmaConsentProblem.CANCEL_NOT_SENT
        result = outcome
        return outcome
    }
}
