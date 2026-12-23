package com.example.data.model

import java.util.UUID

data class ReminderItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val timeDescription: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isDone: Boolean = false
)
