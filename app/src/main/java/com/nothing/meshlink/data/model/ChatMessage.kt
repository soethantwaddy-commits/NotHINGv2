package com.nothing.meshlink.data.model

data class ChatMessage(
    val id: String,
    val text: String,
    val isOutgoing: Boolean,
    val timestampMillis: Long,
    val deliveryState: DeliveryState = DeliveryState.PENDING
) {
    enum class DeliveryState { PENDING, SENT, DELIVERED, READ, FAILED }
}
