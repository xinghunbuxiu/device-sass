package com.lixh.device.capability

import java.util.Collections

class CapabilitySnapshot(capabilities: List<CapabilityDescriptor>) {
    val capabilities: List<CapabilityDescriptor> =
        Collections.unmodifiableList(ArrayList(capabilities))

    init {
        require(this.capabilities.map { it.id }.distinct().size == this.capabilities.size) {
            "Capability IDs must be unique within a snapshot"
        }
    }

    fun find(id: CapabilityId): CapabilityDescriptor? =
        capabilities.firstOrNull { it.id == id }

    override fun equals(other: Any?): Boolean =
        this === other || (other is CapabilitySnapshot && capabilities == other.capabilities)

    override fun hashCode(): Int = capabilities.hashCode()

    override fun toString(): String = "CapabilitySnapshot(capabilities=$capabilities)"
}
