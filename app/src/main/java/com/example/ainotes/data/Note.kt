package com.example.ainotes.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "notes")
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
    val reminderDate: Long? = null,
    val reminderEnabled: Boolean = false,
    val category: String = "general",
    val color: Int = 0,
    val repeatType: String? = null,
    val repeatInterval: Long? = null
)
