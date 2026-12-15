package com.lixh.device.capability

data class CapabilitySnapshot(
    val capabilities: List<CapabilityDescriptor>
) {
    init {
        require(capabilities.map { it.id }.distinct().size == capabilities.size) {
            "Capability IDs must be unique within a snapshot"
        }
    }

    fun find(id: CapabilityId): CapabilityDescriptor? =
        capabilities.firstOrNull { it.id == id }
}
