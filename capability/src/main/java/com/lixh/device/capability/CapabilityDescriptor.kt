package com.lixh.device.capability

@JvmInline
value class CapabilityId(val value: String) {
    init {
        require(value.matches(Regex("[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*)*"))) {
            "CapabilityId must be a lowercase dotted identifier"
        }
    }
}

enum class CapabilityState {
    AVAILABLE,
    REQUIRES_USER_ACTION,
    UNAVAILABLE,
    ERROR
}

data class CapabilityDescriptor(
    val id: CapabilityId,
    val state: CapabilityState,
    val providerId: String,
    val providerVersion: String? = null,
    val reasonCode: String? = null
) {
    init {
        require(providerId.isNotBlank()) { "providerId must not be blank" }
        require(providerVersion == null || providerVersion.isNotBlank()) {
            "providerVersion must be null or non-blank"
        }
        require(reasonCode == null || reasonCode.isNotBlank()) {
            "reasonCode must be null or non-blank"
        }
    }
}
