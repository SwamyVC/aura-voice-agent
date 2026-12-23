package com.example.data.model

enum class VoiceState {
    IDLE,
    REQUESTING_PERMISSION,
    LISTENING,
    TRANSCRIBING,
    PLANNING,
    PROCESSING,
    AWAITING_APPROVAL,
    SPEAKING,
    ERROR;

    val isBusy: Boolean
        get() = this == LISTENING || this == TRANSCRIBING || this == PLANNING || this == PROCESSING || this == SPEAKING
}
