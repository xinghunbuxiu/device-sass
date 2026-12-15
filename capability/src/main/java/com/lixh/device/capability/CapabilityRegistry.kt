package com.lixh.device.capability

class CapabilityRegistry(providers: List<CapabilityProvider>) {
    private val providers: List<CapabilityProvider>

    init {
        require(providers.map { it.capabilityId }.distinct().size == providers.size) {
            "Each capability ID must have exactly one provider"
        }
        require(providers.all { it.providerId.isNotBlank() }) {
            "Provider IDs must not be blank"
        }
        require(providers.all { it.providerVersion == null || it.providerVersion!!.isNotBlank() }) {
            "Provider versions must be null or non-blank"
        }
        this.providers = providers.sortedBy { it.capabilityId.value }
    }

    fun snapshot(): CapabilitySnapshot = CapabilitySnapshot(
        capabilities = providers.map { provider ->
            val state = try {
                provider.inspect()
            } catch (_: Exception) {
                CapabilityState.ERROR
            }

            val reason = if (state == CapabilityState.ERROR) {
                "provider_inspection_failed"
            } else {
                provider.reasonCode(state)
            }

            CapabilityDescriptor(
                id = provider.capabilityId,
                state = state,
                providerId = provider.providerId,
                providerVersion = provider.providerVersion,
                reasonCode = reason
            )
        }
    )
}
