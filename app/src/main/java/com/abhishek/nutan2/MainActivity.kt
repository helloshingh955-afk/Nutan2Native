package com.abhishek.nutan2

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {
    private val subjects = listOf("M" to "Math", "E" to "English", "R" to "Reasoning", "G" to "GK", "K" to "Mock", "C" to "Computer", "O" to "Other", "X" to "Extra")
    private var currentSubject = "M"
    private var isRunning = false
    private val subjectSeconds = mutableMapOf<String, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timerDisplay: TextView
    private lateinit var btnStart: Button
    private lateinit var container: FrameLayout
    private var activeTab = "TASKS"
    private val prefs by lazy { getSharedPreferences("nutan2_store", Context.MODE_PRIVATE) }

    private val ticker = object : Runnable {
        override fun run() {
            if (isRunning) {
                val next = (subjectSeconds[currentSubject] ?: 0L) + 1L
                subjectSeconds[currentSubject] = next
                timerDisplay.text = NativeEngine.formatTime(next)
                saveTimers()
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        loadTimers()

        timerDisplay = findViewById(R.id.timerDisplay)
        btnStart = findViewById(R.id.btnStartTimer)
        container = findViewById(R.id.contentContainer)

        setupSubjectRow()
        setupTabs()

        btnStart.setOnClickListener {
            isRunning = !isRunning
            btnStart.text = if (isRunning) "Pause" else "Start"
            if (isRunning) handler.postDelayed(ticker, 1000) else handler.removeCallbacks(ticker)
        }

        renderTab()
    }

    private fun setupSubjectRow() {
        val row = findViewById<LinearLayout>(R.id.subjectRow)
        row.removeAllViews()
        val badge = findViewById<TextView>(R.id.activeSubjectBadge)
        val nameTv = findViewById<TextView>(R.id.activeSubjectName)

        subjects.forEach { (code, name) ->
            val btn = Button(this).apply {
                val mins = (subjectSeconds[code] ?: 0L) / 60L
                text = "$code\n${mins}m"
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(if (code == currentSubject) Color.parseColor("#6C5CE7") else Color.parseColor("#23273E"))
                setOnClickListener {
                    currentSubject = code
                    badge.text = code
                    nameTv.text = name
                    timerDisplay.text = NativeEngine.formatTime(subjectSeconds[code] ?: 0L)
                    setupSubjectRow()
                }
            }
            val lp = LinearLayout.LayoutParams(125, 110).apply { setMargins(6, 0, 6, 0) }
            row.addView(btn, lp)
        }
    }

    private fun setupTabs() {
        val tabs = mapOf(
            R.id.tabTasks to "TASKS",
            R.id.tabTS to "TS",
            R.id.tabCalendar to "CAL",
            R.id.tabCountdown to "EXAM",
            R.id.tabSyllabus to "SYLL"
        )
        tabs.forEach { (id, name) ->
            findViewById<Button>(id).setOnClickListener {
                activeTab = name
                tabs.keys.forEach { tid ->
                    findViewById<Button>(tid).setTextColor(
                        if (tid == id) Color.parseColor("#6C5CE7") else Color.parseColor("#8A92B2")
                    )
                }
                renderTab()
            }
        }
    }

    private fun renderTab() {
        container.removeAllViews()
        when (activeTab) {
            "TASKS" -> renderTasksView()
            "TS" -> renderTSView()
            "CAL" -> renderSimpleInfo("Calendar & Heatmap", "Weekly/Monthly comparison + Spaced Revision (#1 +0, #2 +1, #3 +7, #4 +30)")
            "EXAM" -> renderSimpleInfo("Exam Countdown", "CGL 21/01/2027 • Daily 8h projection")
            "SYLL" -> renderSyllabusView()
        }
    }

    private fun renderTasksView() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val addBtn = Button(this).apply {
            text = "+ Add Task (New goes to Bottom)"
            setBackgroundColor(Color.parseColor("#6C5CE7"))
            setTextColor(Color.WHITE)
            setOnClickListener { showAddDialog("tasks") }
        }
        root.addView(addBtn)

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // FIFO: Purana upar, naya neeche
        val arr = JSONArray(prefs.getString("tasks", "[]"))
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Color.parseColor("#171A2B"))
                setPadding(24, 20, 24, 20)
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 12, 0, 0)
            }
            val tv = TextView(this).apply {
                text = "[${obj.getString("sub")}] ${obj.getString("title")}\n${obj.getString("date")}"
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val delBtn = Button(this).apply {
                text = "Del"
                setBackgroundColor(Color.parseColor("#D63031"))
                setTextColor(Color.WHITE)
                setOnClickListener {
                    arr.remove(i)
                    prefs.edit().putString("tasks", arr.toString()).apply()
                    renderTasksView()
                }
            }
            card.addView(tv)
            card.addView(delBtn)
            list.addView(card, lp)
        }
        scroll.addView(list)
        root.addView(scroll)
        container.addView(root)
    }

    private fun renderTSView() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(10, 10, 10, 10) }
        val input = EditText(this).apply {
            hint = "HHMM (e.g. 0659 for 6h 59m)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val out = TextView(this).apply {
            text = "Standalone T/S Timer Ready"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(0, 20, 0, 0)
        }
        val btn = Button(this).apply {
            text = "+ Create Timer"
            setBackgroundColor(Color.parseColor("#6C5CE7"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val secs = NativeEngine.parseHHMM(input.text.toString().trim())
                out.text = if (secs > 0) "Timer Set: ${NativeEngine.formatTime(secs)}" else "Stopwatch Mode: 00:00:00"
            }
        }
        root.addView(input)
        root.addView(btn)
        root.addView(out)
        container.addView(root)
    }

    private fun renderSyllabusView() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val addBtn = Button(this).apply {
            text = "+ Add Syllabus Topic"
            setBackgroundColor(Color.parseColor("#6C5CE7"))
            setTextColor(Color.WHITE)
            setOnClickListener { showAddDialog("syllabus") }
        }
        root.addView(addBtn)
        val arr = JSONArray(prefs.getString("syllabus", "[]"))
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val tv = TextView(this).apply {
                text = "[${obj.getString("sub")}] ${obj.getString("title")}"
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#171A2B"))
                setPadding(24, 24, 24, 24)
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 10, 0, 0) }
            list.addView(tv, lp)
        }
        scroll.addView(list)
        root.addView(scroll)
        container.addView(root)
    }

    private fun renderSimpleInfo(title: String, body: String) {
        val tv = TextView(this).apply {
            text = "$title\n\n$body"
            setTextColor(Color.WHITE)
            textSize = 15f
            setBackgroundColor(Color.parseColor("#171A2B"))
            setPadding(30, 30, 30, 30)
        }
        container.addView(tv)
    }

    private fun showAddDialog(key: String) {
        val input = EditText(this).apply { hint = "Enter title..." }
        AlertDialog.Builder(this)
            .setTitle("Add Item ($currentSubject)")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val arr = JSONArray(prefs.getString(key, "[]"))
                    val obj = JSONObject().apply {
                        put("sub", currentSubject)
                        put("title", txt)
                        put("ts", System.currentTimeMillis())
                        put("date", SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()))
                    }
                    arr.put(obj) // Appends to end = FIFO
                    prefs.edit().putString(key, arr.toString()).apply()
                    renderTab()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveTimers() {
        val ed = prefs.edit()
        subjectSeconds.forEach { (k, v) -> ed.putLong("sec_$k", v) }
        ed.apply()
    }

    private fun loadTimers() {
        subjects.forEach { (code, _) -> subjectSeconds[code] = prefs.getLong("sec_$code", 0L) }
    }
}
