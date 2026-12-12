package com.example.ainotes

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.ainotes.data.AppDatabase
import com.example.ainotes.data.Note
import com.example.ainotes.databinding.ActivityMainBinding
import com.example.ainotes.notifications.ReminderWorker
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.regex.Pattern

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: NotesAdapter
    private lateinit var db: AppDatabase

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (!isGranted) {
            Toast.makeText(this, "Разрешите уведомления", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = AppDatabase.getDatabase(this)
        setupRecyclerView()
        setupListeners()
        loadNotes()
        requestNotificationPermission()
    }

    private fun setupRecyclerView() {
        adapter = NotesAdapter()
        binding.notesRecycler.layoutManager = LinearLayoutManager(this)
        binding.notesRecycler.adapter = adapter
    }

    private fun setupListeners() {
        binding.btnAdd.setOnClickListener {
            val text = binding.inputNote.text.toString().trim()
            if (text.isNotEmpty()) {
                addNote(text)
                binding.inputNote.text.clear()
            }
        }
    }

    private fun addNote(text: String) {
        lifecycleScope.launch {
            try {
                val reminderDate = parseReminderDate(text)
                val note = Note(
                    text = text,
                    reminderDate = reminderDate,
                    reminderEnabled = reminderDate != null
                )
                val noteId = db.noteDao().insert(note)
                if (reminderDate != null) {
                    ReminderWorker.scheduleReminder(
                        this@MainActivity, noteId, text, reminderDate
                    )
                }
                loadNotes()
                Toast.makeText(this@MainActivity, "Заметка добавлена", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun parseReminderDate(text: String): Long? {
        val lowerText = text.lowercase()
        val minutesPattern = Pattern.compile("через\\s+(\\d+)\\s+минут")
        val minutesMatcher = minutesPattern.matcher(lowerText)
        if (minutesMatcher.find()) {
            return System.currentTimeMillis() + minutesMatcher.group(1).toLong() * 60 * 1000
        }
        val hoursPattern = Pattern.compile("через\\s+(\\d+)\\s+час")
        val hoursMatcher = hoursPattern.matcher(lowerText)
        if (hoursMatcher.find()) {
            return System.currentTimeMillis() + hoursMatcher.group(1).toLong() * 60 * 60 * 1000
        }
        if (lowerText.contains("завтра")) {
            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, 1)
            cal.set(Calendar.HOUR_OF_DAY, 9)
            cal.set(Calendar.MINUTE, 0)
            return cal.timeInMillis
        }
        return null
    }

    private fun loadNotes() {
        lifecycleScope.launch {
            val notes = db.noteDao().getAllNotes()
            adapter.submitList(notes)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            when {
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED -> { }
                else -> requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
