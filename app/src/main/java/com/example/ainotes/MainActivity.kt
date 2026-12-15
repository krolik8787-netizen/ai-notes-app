package com.example.ainotes

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.ainotes.data.AppDatabase
import com.example.ainotes.data.Note
import com.example.ainotes.databinding.ActivityMainBinding
import com.example.ainotes.notifications.ReminderWorker
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: NotesAdapter
    private lateinit var db: AppDatabase
    private var currentNotes: List<Note> = emptyList()
    private var searchQuery = ""

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) startVoiceInput()
        else Toast.makeText(this, "Нет доступа к микрофону", Toast.LENGTH_SHORT).show()
    }

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim() ?: ""
            if (spoken.isNotEmpty()) {
                binding.inputNote.setText(spoken)
                showReminderDialog(spoken)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        db = AppDatabase.getDatabase(this)
        setupRecyclerView()
        setupListeners()
        setupSearch()
        loadNotes()
        requestNotificationPermission()
    }

    private fun setupRecyclerView() {
        adapter = NotesAdapter(
            onNoteClick = { note -> showEditDialog(note) },
            onNoteLongClick = { note -> showActionDialog(note) }
        )
        binding.notesRecycler.layoutManager = LinearLayoutManager(this)
        binding.notesRecycler.adapter = adapter
        binding.notesRecycler.itemAnimator = DefaultItemAnimator().apply {
            addDuration = 300
            removeDuration = 300
            moveDuration = 300
            changeDuration = 300
        }
        val swipeHandler = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val note = currentNotes[vh.adapterPosition]
                deleteNote(note)
            }
        }
        ItemTouchHelper(swipeHandler).attachToRecyclerView(binding.notesRecycler)
    }

    private fun setupListeners() {
        binding.btnAdd.setOnClickListener {
            val text = binding.inputNote.text?.toString()?.trim() ?: ""
            if (text.isNotEmpty()) showReminderDialog(text)
        }
        binding.btnCalendar.setOnClickListener { showCalendarPicker() }
        binding.btnVoice.setOnClickListener { checkMicAndStart() }
    }

    private fun checkMicAndStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else startVoiceInput()
    }

    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "🎙 Скажите заметку...")
        }
        try { speechLauncher.launch(intent) }
        catch (e: Exception) { Toast.makeText(this, "Голосовой ввод недоступен", Toast.LENGTH_SHORT).show() }
    }

    private fun setupSearch() {
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim() ?: ""
                filterNotes()
            }
        })
    }

    private fun showReminderDialog(text: String) {
        val options = arrayOf("Без напоминания", "Через 1 минуту", "Через 10 минут", "Через 1 час", "Выбрать дату/время", "Повторяющееся")
        AlertDialog.Builder(this)
            .setTitle("Напоминание")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> addNote(text, null, null)
                    1 -> addNote(text, System.currentTimeMillis() + 60_000L, null)
                    2 -> addNote(text, System.currentTimeMillis() + 600_000L, null)
                    3 -> addNote(text, System.currentTimeMillis() + 3_600_000L, null)
                    4 -> showDateTimePicker(text)
                    5 -> showRepeatDialog(text)
                }
            }
            .show()
    }

    private fun showDateTimePicker(text: String) {
        val cal = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            TimePickerDialog(this, { _, h, min ->
                val c = Calendar.getInstance()
                c.set(y, m, d, h, min, 0)
                addNote(text, c.timeInMillis, null)
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun showRepeatDialog(text: String) {
        val options = arrayOf("Каждый день", "Каждую неделю", "Каждый месяц")
        val cal = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            TimePickerDialog(this, { _, h, min ->
                val c = Calendar.getInstance()
                c.set(y, m, d, h, min, 0)
                AlertDialog.Builder(this)
                    .setTitle("Повтор")
                    .setItems(options) { _, which ->
                        val repeatType = when (which) {
                            0 -> "daily"
                            1 -> "weekly"
                            else -> "monthly"
                        }
                        addNote(text, c.timeInMillis, repeatType)
                    }
                    .show()
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun showCalendarPicker() {
        val cal = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            binding.inputNote.append(" ${d}.${m + 1}.${y}")
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun addNote(text: String, reminderDate: Long?, repeatType: String?) {
        lifecycleScope.launch {
            try {
                val note = Note(text = text, reminderDate = reminderDate, reminderEnabled = reminderDate != null, repeatType = repeatType)
                val noteId = db.noteDao().insert(note)
                if (reminderDate != null) ReminderWorker.scheduleReminder(this@MainActivity, noteId, text, reminderDate)
                binding.inputNote.text?.clear()
                Toast.makeText(this@MainActivity, "Заметка добавлена", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showEditDialog(note: Note) {
        val editText = EditText(this).apply { setText(note.text); setPadding(32, 16, 32, 16) }
        AlertDialog.Builder(this)
            .setTitle("Редактировать")
            .setView(editText)
            .setPositiveButton("Сохранить") { _, _ ->
                lifecycleScope.launch {
                    db.noteDao().update(note.copy(text = editText.text.toString()))
                    loadNotes()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showActionDialog(note: Note) {
        val options = arrayOf("Редактировать", "Удалить", "Поделиться")
        AlertDialog.Builder(this)
            .setTitle(note.text.take(30))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEditDialog(note)
                    1 -> deleteNote(note)
                    2 -> shareNote(note)
                }
            }
            .show()
    }

    private fun deleteNote(note: Note) {
        lifecycleScope.launch {
            db.noteDao().delete(note)
            loadNotes()
            Toast.makeText(this@MainActivity, "Удалено", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareNote(note: Note) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, note.text)
        }
        startActivity(Intent.createChooser(intent, "Поделиться"))
    }

    private fun exportNotes() {
        if (currentNotes.isEmpty()) {
            Toast.makeText(this, "Нет заметок для экспорта", Toast.LENGTH_SHORT).show()
            return
        }
        val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val content = currentNotes.joinToString("\n\n") { note -> "📝 ${note.text}\n📅 ${sdf.format(Date(note.createdAt))}" }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, content)
            putExtra(Intent.EXTRA_SUBJECT, "AI Заметки - экспорт")
        }
        startActivity(Intent.createChooser(intent, "Экспортировать заметки"))
    }

    private fun parseReminderDate(text: String): Long? {
        val lower = text.lowercase()
        val m1 = Pattern.compile("через\\s+(\\d+)\\s+минут").matcher(lower)
        if (m1.find()) return System.currentTimeMillis() + m1.group(1)!!.toLong() * 60_000L
        if (Pattern.compile("через\\s+минут").matcher(lower).find()) return System.currentTimeMillis() + 60_000L
        val m2 = Pattern.compile("через\\s+(\\d+)\\s+час").matcher(lower)
        if (m2.find()) return System.currentTimeMillis() + m2.group(1)!!.toLong() * 3_600_000L
        if (Pattern.compile("через\\s+час").matcher(lower).find()) return System.currentTimeMillis() + 3_600_000L
        val m3 = Pattern.compile("в\\s+(\\d{1,2}):(\\d{2})").matcher(lower)
        if (m3.find()) {
            val cal = Calendar.getInstance()
            cal.set(Calendar.HOUR_OF_DAY, m3.group(1)!!.toInt())
            cal.set(Calendar.MINUTE, m3.group(2)!!.toInt())
            cal.set(Calendar.SECOND, 0)
            if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
            return cal.timeInMillis
        }
        if (lower.contains("завтра")) {
            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, 1)
            cal.set(Calendar.HOUR_OF_DAY, 9)
            return cal.timeInMillis
        }
        return null
    }

    private fun loadNotes() {
        lifecycleScope.launch {
            db.noteDao().getAllNotes().collectLatest { notes ->
                currentNotes = notes
                filterNotes()
            }
        }
    }

    private fun filterNotes() {
        val filtered = if (searchQuery.isEmpty()) currentNotes
        else currentNotes.filter { it.text.lowercase().contains(searchQuery.lowercase()) }
        adapter.submitList(filtered)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "🌙 Тема")
        menu.add(0, 2, 1, "📤 Экспорт")
        menu.add(0, 3, 2, "🤖 ИИ")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> toggleTheme()
            2 -> exportNotes()
            3 -> showAiDialog()
        }
        return true
    }

    private fun toggleTheme() {
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val current = prefs.getInt("theme", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        val newMode = when (current) {
            AppCompatDelegate.MODE_NIGHT_YES -> AppCompatDelegate.MODE_NIGHT_NO
            AppCompatDelegate.MODE_NIGHT_NO -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_YES
        }
        AppCompatDelegate.setDefaultNightMode(newMode)
        prefs.edit().putInt("theme", newMode).apply()
        recreate()
    }

    private fun showAiDialog() {
        val editText = EditText(this).apply {
            hint = "Вставьте текст для анализа..."
            setPadding(32, 16, 32, 16)
            minLines = 4
        }
        AlertDialog.Builder(this)
            .setTitle("🤖 ИИ-анализ")
            .setMessage("Извлечёт важные задачи из текста")
            .setView(editText)
            .setPositiveButton("Анализировать") { _, _ -> analyzeWithAi(editText.text.toString()) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun analyzeWithAi(text: String) {
        val lines = text.split("\n", ".", "!", "?")
        val tasks = lines.filter { line ->
            val l = line.lowercase()
            l.contains("нужно") || l.contains("важно") || l.contains("сделать") ||
            l.contains("купить") || l.contains("позвонить") || l.contains("написать") ||
            l.contains("встреча") || l.contains("отчёт")
        }
        if (tasks.isEmpty()) {
            Toast.makeText(this, "Задачи не найдены", Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            for (task in tasks) {
                val trimmed = task.trim()
                if (trimmed.isNotEmpty()) db.noteDao().insert(Note(text = "🤖 $trimmed"))
            }
            loadNotes()
            Toast.makeText(this@MainActivity, "Найдено задач: ${tasks.size}", Toast.LENGTH_LONG).show()
        }
    }
}
