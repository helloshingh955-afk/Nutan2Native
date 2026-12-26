package com.abhishek.nutan2

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private val subjects = listOf(
        "M" to "Math", "E" to "English", "R" to "Reasoning",
        "G" to "GK", "K" to "Mock", "C" to "Computer",
        "O" to "Other", "X" to "Extra"
    )
    private val subColors = mapOf(
        "M" to "#3B82F6", "E" to "#A855F7", "R" to "#F59E0B",
        "G" to "#10B981", "K" to "#EF4444", "C" to "#06B6D4",
        "O" to "#64748B", "X" to "#D63031"
    )

    private var currentSubject = "M"
    private var isRunning = false
    private val subjectSeconds = mutableMapOf<String, Long>()
    private var activeTab = "TASKS"
    private var taskFilter = "TODAY"
    private var selectedDate: String = ""
    private var syllabusFilter = "ALL"
    private var searchQuery = ""
    private var activeTaskId: Long = -1L

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timerDisplay: TextView
    private lateinit var btnStart: Button
    private lateinit var container: FrameLayout
    private lateinit var extraPill: TextView
    private val prefs by lazy { getSharedPreferences("nutan2_store", Context.MODE_PRIVATE) }
    private val dateFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())

    private val ticker = object : Runnable {
        override fun run() {
            var anyRunning = false
            if (isRunning) {
                anyRunning = true
                val next = (subjectSeconds[currentSubject] ?: 0L) + 1L
                subjectSeconds[currentSubject] = next
                timerDisplay.text = NativeEngine.formatTime(next)
                updateExtraPill()
                saveDailySeconds(todayKey(), currentSubject, next)
                if (activeTaskId != -1L) incrementTaskTime(activeTaskId)
                saveTimers()
            }
            if (tickStandaloneTimers()) anyRunning = true
            if (anyRunning && activeTab == "TS") renderTSView()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        selectedDate = todayKey()
        loadTimers()
        ensureDefaultRevisionStages()
        ensureDefaultExam()

        timerDisplay = findViewById(R.id.timerDisplay)
        btnStart = findViewById(R.id.btnStartTimer)
        container = findViewById(R.id.contentContainer)
        extraPill = findViewById(R.id.extraTimerPill)

        timerDisplay.text = NativeEngine.formatTime(subjectSeconds[currentSubject] ?: 0L)
        updateExtraPill()

        findViewById<EditText>(R.id.searchInput).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim()?.lowercase() ?: ""
                renderTab()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        extraPill.setOnClickListener {
            showBackupDialog()
        }

        setupSubjectRow()
        setupTabs()

        btnStart.setOnClickListener {
            isRunning = !isRunning
            btnStart.text = if (isRunning) "Pause" else "Start"
            btnStart.setBackgroundColor(Color.parseColor(if (isRunning) "#D63031" else "#00B894"))
            if (!isRunning) activeTaskId = -1L
            if (activeTab == "TASKS") renderTasksView()
        }

        handler.postDelayed(ticker, 1000)
        renderTab()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        saveTimers()
        super.onDestroy()
    }

    private fun todayKey(): String = dateFmt.format(Date())

    private fun updateExtraPill() {
        val xm = (subjectSeconds["X"] ?: 0L) / 60L
        extraPill.text = "X:${xm}m"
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
                setAllCaps(false)
                setTextColor(Color.WHITE)
                setBackgroundColor(
                    if (code == currentSubject) Color.parseColor(subColors[code] ?: "#6C5CE7")
                    else Color.parseColor("#23273E")
                )
                setOnClickListener {
                    currentSubject = code
                    badge.text = code
                    badge.setBackgroundColor(Color.parseColor(subColors[code] ?: "#6C5CE7"))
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
            "CAL" -> renderCalendarView()
            "EXAM" -> renderCountdownView()
            "SYLL" -> renderSyllabusView()
        }
    }

    // ==================== 1. TASKS TAB (FIFO + Date Strip + Filters) ====================
    private fun renderTasksView() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Date Strip
        val dateScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val dateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -4)
        for (i in 0..9) {
            val dStr = dateFmt.format(cal.time)
            val dayNum = SimpleDateFormat("dd", Locale.getDefault()).format(cal.time)
            val b = Button(this).apply {
                text = dayNum
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(if (dStr == selectedDate) Color.parseColor("#6C5CE7") else Color.parseColor("#171A2B"))
                setOnClickListener {
                    selectedDate = dStr
                    taskFilter = "TODAY"
                    renderTasksView()
                }
            }
            dateRow.addView(b, LinearLayout.LayoutParams(105, 92).apply { setMargins(4, 0, 4, 0) })
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        dateScroll.addView(dateRow)
        root.addView(dateScroll)

        // Filter & Add Row
        val fRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 10)
        }
        listOf("TODAY" to "Today", "MISSED" to "Missed", "ALL" to "All").forEach { (k, lbl) ->
            val fb = Button(this).apply {
                text = lbl
                textSize = 11f
                setAllCaps(false)
                setTextColor(Color.WHITE)
                setBackgroundColor(if (taskFilter == k) Color.parseColor("#6C5CE7") else Color.parseColor("#23273E"))
                setOnClickListener { taskFilter = k; renderTasksView() }
            }
            fRow.addView(fb, LinearLayout.LayoutParams(0, 92, 1f).apply { setMargins(4, 0, 4, 0) })
        }
        val addBtn = Button(this).apply {
            text = "+ Add"
            textSize = 11f
            setAllCaps(false)
            setBackgroundColor(Color.parseColor("#00B894"))
            setTextColor(Color.WHITE)
            setOnClickListener { showAddTaskDialog() }
        }
        fRow.addView(addBtn, LinearLayout.LayoutParams(0, 92, 1f).apply { setMargins(4, 0, 4, 0) })
        root.addView(fRow)

        // Task List (FIFO order: oldest on top, newest at bottom)
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arr = JSONArray(prefs.getString("tasks", "[]"))
        val today = todayKey()

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val title = obj.getString("title")
            val date = obj.getString("date")
            val done = obj.optBoolean("done", false)
            val sub = obj.getString("sub")
            val tid = obj.getLong("ts")
            val secs = obj.optLong("secs", 0L)

            if (searchQuery.isNotEmpty() && !title.lowercase().contains(searchQuery)) continue
            val show = when (taskFilter) {
                "TODAY" -> date == selectedDate
                "MISSED" -> !done && date < today
                else -> true
            }
            if (!show) continue

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#171A2B"))
                setPadding(12, 14, 12, 14)
            }

            // Up/Down Reorder
            val mvCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val upBtn = TextView(this).apply {
                text = "▲"
                setTextColor(Color.parseColor("#8A92B2"))
                textSize = 11f
                setPadding(8, 2, 8, 2)
                setOnClickListener { if (i > 0) swapTasks(arr, i, i - 1) }
            }
            val dnBtn = TextView(this).apply {
                text = "▼"
                setTextColor(Color.parseColor("#8A92B2"))
                textSize = 11f
                setPadding(8, 2, 8, 2)
                setOnClickListener { if (i < arr.length() - 1) swapTasks(arr, i, i + 1) }
            }
            mvCol.addView(upBtn); mvCol.addView(dnBtn)
            card.addView(mvCol)

            // Checkbox
            val cb = CheckBox(this).apply {
                isChecked = done
                setOnCheckedChangeListener { _, checked ->
                    obj.put("done", checked)
                    prefs.edit().putString("tasks", arr.toString()).apply()
                    renderTasksView()
                }
            }
            card.addView(cb)

            // Subject Badge
            val badge = TextView(this).apply {
                text = sub
                setTextColor(Color.WHITE)
                textSize = 11f
                setBackgroundColor(Color.parseColor(subColors[sub] ?: "#6C5CE7"))
                setPadding(14, 6, 14, 6)
            }
            card.addView(badge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(6, 0, 12, 0) })

            // Title & Time
            val tv = TextView(this).apply {
                val mins = secs / 60
                val hh = mins / 60
                val mm = mins % 60
                text = "$title\n${String.format("%02d:%02d", hh, mm)} • $date"
                setTextColor(if (done) Color.parseColor("#8A92B2") else Color.WHITE)
                textSize = 13f
                if (done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                setOnClickListener { showEditTaskDialog(arr, i) }
            }
            card.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            // Play Button
            val playBtn = Button(this).apply {
                val playingThis = isRunning && activeTaskId == tid
                text = if (playingThis) "⏸" else "▶"
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(if (playingThis) "#D63031" else "#2D325A"))
                setOnClickListener {
                    if (playingThis) {
                        isRunning = false; activeTaskId = -1L; btnStart.text = "Start"
                    } else {
                        currentSubject = sub; activeTaskId = tid; isRunning = true; btnStart.text = "Pause"
                        setupSubjectRow()
                    }
                    renderTasksView()
                }
            }
            card.addView(playBtn, LinearLayout.LayoutParams(95, 85).apply { setMargins(4, 0, 4, 0) })

            // Delete
            val delBtn = Button(this).apply {
                text = "✕"
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#472028"))
                setOnClickListener {
                    arr.remove(i)
                    prefs.edit().putString("tasks", arr.toString()).apply()
                    renderTasksView()
                }
            }
            card.addView(delBtn, LinearLayout.LayoutParams(82, 85))

            list.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 0) })
        }
        scroll.addView(list)
        root.addView(scroll)
        container.addView(root)
    }

    private fun swapTasks(arr: JSONArray, i: Int, j: Int) {
        val tmp = arr.getJSONObject(i)
        arr.put(i, arr.getJSONObject(j))
        arr.put(j, tmp)
        prefs.edit().putString("tasks", arr.toString()).apply()
        renderTasksView()
    }

    private fun incrementTaskTime(tid: Long) {
        val arr = JSONArray(prefs.getString("tasks", "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getLong("ts") == tid) {
                o.put("secs", o.optLong("secs", 0L) + 1L)
                prefs.edit().putString("tasks", arr.toString()).apply()
                return
            }
        }
    }

    private fun showAddTaskDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 0) }
        val input = EditText(this).apply { hint = "Task title..." }
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle("Add Task [$currentSubject] (FIFO: Bottom)")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val arr = JSONArray(prefs.getString("tasks", "[]"))
                    val obj = JSONObject().apply {
                        put("sub", currentSubject)
                        put("title", txt)
                        put("ts", System.currentTimeMillis())
                        put("date", selectedDate)
                        put("done", false)
                        put("secs", 0L)
                    }
                    arr.put(obj) // Always appends to bottom
                    prefs.edit().putString("tasks", arr.toString()).apply()
                    renderTasksView()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditTaskDialog(arr: JSONArray, idx: Int) {
        val obj = arr.getJSONObject(idx)
        val input = EditText(this).apply { setText(obj.getString("title")) }
        AlertDialog.Builder(this)
            .setTitle("Edit Task")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                obj.put("title", input.text.toString().trim())
                prefs.edit().putString("tasks", arr.toString()).apply()
                renderTasksView()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==================== 2. T/S TAB (Standalone Multi-Timers) ====================
    private fun renderTSView() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val hhmm = EditText(this).apply {
            hint = "0659"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 13f
        }
        val label = EditText(this).apply {
            hint = "Label..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 13f
        }
        val createBtn = Button(this).apply {
            text = "+ Create"
            textSize = 11f
            setAllCaps(false)
            setBackgroundColor(Color.parseColor("#6C5CE7"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val secs = NativeEngine.parseHHMM(hhmm.text.toString().trim())
                val arr = JSONArray(prefs.getString("ts_timers", "[]"))
                arr.put(JSONObject().apply {
                    put("id", System.currentTimeMillis())
                    put("label", label.text.toString().trim().ifEmpty { if (secs > 0) "Timer" else "Stopwatch" })
                    put("isTimer", secs > 0)
                    put("secs", secs)
                    put("running", false)
                })
                prefs.edit().putString("ts_timers", arr.toString()).apply()
                renderTSView()
            }
        }
        row.addView(hhmm, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f))
        row.addView(createBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 96))
        root.addView(row)

        val purgeBtn = Button(this).apply {
            text = "24h Purge All"
            textSize = 11f
            setAllCaps(false)
            setBackgroundColor(Color.parseColor("#23273E"))
            setTextColor(Color.parseColor("#8A92B2"))
            setOnClickListener {
                prefs.edit().putString("ts_timers", "[]").apply()
                renderTSView()
            }
        }
        root.addView(purgeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 80))

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arr = JSONArray(prefs.getString("ts_timers", "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#171A2B"))
                setPadding(20, 18, 20, 18)
            }
            val tv = TextView(this).apply {
                text = "${o.getString("label")}\n${NativeEngine.formatTime(o.getLong("secs"))}"
                setTextColor(Color.WHITE)
                textSize = 15f
            }
            card.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val rBtn = Button(this).apply {
                val run = o.getBoolean("running")
                text = if (run) "Pause" else "Start"
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(if (run) "#D63031" else "#00B894"))
                setOnClickListener {
                    o.put("running", !run)
                    prefs.edit().putString("ts_timers", arr.toString()).apply()
                    renderTSView()
                }
            }
            card.addView(rBtn, LinearLayout.LayoutParams(160, 88).apply { setMargins(6, 0, 6, 0) })

            val dBtn = Button(this).apply {
                text = "✕"
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#472028"))
                setOnClickListener {
                    arr.remove(i)
                    prefs.edit().putString("ts_timers", arr.toString()).apply()
                    renderTSView()
                }
            }
            card.addView(dBtn, LinearLayout.LayoutParams(90, 88))
            list.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 10, 0, 0) })
        }
        scroll.addView(list)
        root.addView(scroll)
        container.addView(root)
    }

    private fun tickStandaloneTimers(): Boolean {
        val arr = JSONArray(prefs.getString("ts_timers", "[]"))
        var changed = false
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getBoolean("running")) {
                changed = true
                val isTimer = o.getBoolean("isTimer")
                var s = o.getLong("secs")
                s = if (isTimer) maxOf(0L, s - 1L) else s + 1L
                o.put("secs", s)
                if (isTimer && s == 0L) o.put("running", false)
            }
        }
        if (changed) prefs.edit().putString("ts_timers", arr.toString()).apply()
        return changed
    }

    // ==================== 3. CALENDAR TAB (Heatmap + Spaced Revision) ====================
    private fun renderCalendarView() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 4, 4, 24) }

        // Study Heatmap Grid (current month)
        val cal = Calendar.getInstance()
        val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time)
        root.addView(TextView(this).apply {
            text = "Study Heatmap • $monthTitle"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(8, 8, 8, 12)
        })

        val grid = GridLayout(this).apply { columnCount = 7 }
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val ym = SimpleDateFormat("/MM/yyyy", Locale.getDefault()).format(cal.time)

        for (d in 1..maxDay) {
            val key = String.format("%02d%s", d, ym)
            val secs = getDailyTotalSeconds(key)
            val lvl = NativeEngine.heatmapLevel(secs)
            val bg = when (lvl) {
                4 -> "#F1C40F" // 8h+ Yellow
                3 -> "#00B894"
                2 -> "#00897B"
                1 -> "#1E4D45"
                else -> "#171A2B"
            }
            val cell = TextView(this).apply {
                val hrs = String.format("%.1fh", secs / 3600.0)
                text = if (secs > 0) "$d\n$hrs" else "$d\n-"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(if (lvl == 4) Color.BLACK else Color.WHITE)
                setBackgroundColor(Color.parseColor(bg))
                setPadding(4, 10, 4, 10)
            }
            val glp = GridLayout.LayoutParams().apply {
                width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(3, 3, 3, 3)
            }
            grid.addView(cell, glp)
        }
        root.addView(grid)

        // Spaced Revision Model
        root.addView(TextView(this).apply {
            text = "\nSpaced Revision Model"
            setTextColor(Color.WHITE); textSize = 15f; setPadding(8, 12, 8, 8)
        })
        val revArr = JSONArray(prefs.getString("rev_stages", "[0,1,7,30]"))
        val revRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until revArr.length()) {
            val tag = TextView(this).apply {
                text = "#${i + 1} Day +${revArr.getInt(i)}"
                setTextColor(Color.WHITE)
                textSize = 11f
                setBackgroundColor(Color.parseColor("#23273E"))
                setPadding(18, 12, 18, 12)
            }
            revRow.addView(tag, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(6, 0, 6, 0) })
        }
        root.addView(revRow)

        // Subject-Wise Bars
        root.addView(TextView(this).apply {
            text = "\nSubject-Wise Total Study"
            setTextColor(Color.WHITE); textSize = 15f; setPadding(8, 16, 8, 8)
        })
        val maxSec = maxOf(60L, subjects.filter { it.first != "X" }.maxOf { subjectSeconds[it.first] ?: 0L })
        subjects.filter { it.first != "X" }.forEach { (code, name) ->
            val s = subjectSeconds[code] ?: 0L
            val label = TextView(this).apply {
                text = String.format("[%s] %s — %.1fh", code, name, s / 3600.0)
                setTextColor(Color.WHITE); textSize = 12f
                setPadding(8, 8, 8, 2)
            }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = ((s * 100) / maxSec).toInt()
            }
            root.addView(label); root.addView(bar)
        }

        scroll.addView(root)
        container.addView(scroll)
    }

    // ==================== 4. COUNTDOWN TAB (Exam Targets & Projection) ====================
    private fun renderCountdownView() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val addExamBtn = Button(this).apply {
            text = "+ Add Exam Target"
            setAllCaps(false)
            setBackgroundColor(Color.parseColor("#6C5CE7"))
            setTextColor(Color.WHITE)
            setOnClickListener { showAddExamDialog() }
        }
        root.addView(addExamBtn)

        val arr = JSONArray(prefs.getString("exams", "[]"))
        var firstDaysLeft = 26
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val title = o.getString("title")
            val targetDate = o.getString("date")
            val daysLeft = computeDaysLeft(targetDate)
            if (i == 0) firstDaysLeft = daysLeft
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#5B46E8"))
                setPadding(24, 24, 24, 24)
            }
            card.addView(TextView(this).apply {
                text = "$title  •  $targetDate"
                setTextColor(Color.WHITE); textSize = 14f
            })
            card.addView(TextView(this).apply {
                text = "$daysLeft Days Left  •  At 8h/day = ${daysLeft * 8} Hrs"
                setTextColor(Color.WHITE); textSize = 18f
                setPadding(0, 6, 0, 0)
            })
            root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 12, 0, 0) })
        }

        root.addView(TextView(this).apply {
            text = "\nSubject-Wise Projection (x $firstDaysLeft days)"
            setTextColor(Color.WHITE); textSize = 14f; setPadding(6, 12, 6, 6)
        })
        subjects.filter { it.first != "X" }.forEach { (code, name) ->
            val avgDaily = (subjectSeconds[code] ?: 0L)
            val projHrs = NativeEngine.projectHours(avgDaily, firstDaysLeft)
            val row = TextView(this).apply {
                text = String.format("[%s] %-10s  →  %.1fh projected", code, name, projHrs)
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#171A2B"))
                setPadding(20, 14, 20, 14)
            }
            root.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 6, 0, 0) })
        }

        scroll.addView(root)
        container.addView(scroll)
    }

    private fun computeDaysLeft(ddmmyyyy: String): Int {
        return try {
            val target = dateFmt.parse(ddmmyyyy) ?: return 0
            val diff = target.time - System.currentTimeMillis()
            maxOf(0, (diff / (1000L * 60 * 60 * 24)).toInt())
        } catch (_: Exception) { 0 }
    }

    private fun showAddExamDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 0) }
        val tIn = EditText(this).apply { hint = "Exam Title (e.g. CGL)" }
        val dIn = EditText(this).apply { hint = "Date (DD/MM/YYYY)" }
        box.addView(tIn); box.addView(dIn)
        AlertDialog.Builder(this)
            .setTitle("Add Exam Target")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val arr = JSONArray(prefs.getString("exams", "[]"))
                arr.put(JSONObject().apply {
                    put("title", tIn.text.toString().trim().ifEmpty { "Exam" })
                    put("date", dIn.text.toString().trim().ifEmpty { "21/01/2027" })
                })
                prefs.edit().putString("exams", arr.toString()).apply()
                renderCountdownView()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==================== 5. SYLLABUS TAB (Vault + Notes) ====================
    private fun renderSyllabusView() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val pillRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("ALL", "M", "E", "R", "G", "K", "C", "O").forEach { code ->
            val pb = Button(this).apply {
                text = code
                textSize = 10f
                setTextColor(Color.WHITE)
                setBackgroundColor(if (syllabusFilter == code) Color.parseColor("#6C5CE7") else Color.parseColor("#23273E"))
                setOnClickListener { syllabusFilter = code; renderSyllabusView() }
            }
            pillRow.addView(pb, LinearLayout.LayoutParams(0, 82, 1f).apply { setMargins(2, 0, 2, 0) })
        }
        root.addView(pillRow)

        val addBtn = Button(this).apply {
            text = "+ Add Syllabus Topic"
            setAllCaps(false)
            setBackgroundColor(Color.parseColor("#00B894"))
            setTextColor(Color.WHITE)
            setOnClickListener { showAddSyllabusDialog() }
        }
        root.addView(addBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 90).apply { setMargins(0, 8, 0, 8) })

        val arr = JSONArray(prefs.getString("syllabus", "[]"))
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val sub = obj.getString("sub")
            val title = obj.getString("title")
            val note = obj.optString("note", "Tap to add Instructions, Source & Link")
            if (syllabusFilter != "ALL" && sub != syllabusFilter) continue
            if (searchQuery.isNotEmpty() && !title.lowercase().contains(searchQuery)) continue

            val tv = TextView(this).apply {
                text = "[$sub] $title\n$note"
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#171A2B"))
                setPadding(22, 18, 22, 18)
                setOnClickListener { showEditSyllabusDialog(arr, i) }
            }
            list.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 0) })
        }
        scroll.addView(list)
        root.addView(scroll)
        container.addView(root)
    }

    private fun showAddSyllabusDialog() {
        val input = EditText(this).apply { hint = "Topic title..." }
        AlertDialog.Builder(this)
            .setTitle("Add Syllabus [$currentSubject]")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val arr = JSONArray(prefs.getString("syllabus", "[]"))
                    arr.put(JSONObject().apply {
                        put("sub", currentSubject)
                        put("title", txt)
                        put("note", "Tap to add Instructions, Source & Link")
                    })
                    prefs.edit().putString("syllabus", arr.toString()).apply()
                    renderSyllabusView()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditSyllabusDialog(arr: JSONArray, idx: Int) {
        val o = arr.getJSONObject(idx)
        val input = EditText(this).apply { setText(o.optString("note", "")) }
        AlertDialog.Builder(this)
            .setTitle(o.getString("title"))
            .setView(input)
            .setPositiveButton("Save Note") { _, _ ->
                o.put("note", input.text.toString().trim())
                prefs.edit().putString("syllabus", arr.toString()).apply()
                renderSyllabusView()
            }
            .setNeutralButton("Delete") { _, _ ->
                arr.remove(idx)
                prefs.edit().putString("syllabus", arr.toString()).apply()
                renderSyllabusView()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==================== BACKUP & STORAGE HELPERS ====================
    private fun showBackupDialog() {
        val data = JSONObject().apply {
            put("tasks", JSONArray(prefs.getString("tasks", "[]")))
            put("syllabus", JSONArray(prefs.getString("syllabus", "[]")))
            put("exams", JSONArray(prefs.getString("exams", "[]")))
        }.toString()
        AlertDialog.Builder(this)
            .setTitle("Backup JSON")
            .setMessage("Copy your Nutan 2 data to clipboard?")
            .setPositiveButton("Copy Backup") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Nutan2Backup", data))
                Toast.makeText(this, "Backup copied!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun saveDailySeconds(dateKey: String, sub: String, secs: Long) {
        prefs.edit().putLong("day_${dateKey}_$sub", secs).apply()
    }

    private fun getDailyTotalSeconds(dateKey: String): Long {
        return subjects.filter { it.first != "X" }.sumOf { prefs.getLong("day_${dateKey}_${it.first}", 0L) }
    }

    private fun saveTimers() {
        val ed = prefs.edit()
        subjectSeconds.forEach { (k, v) -> ed.putLong("sec_$k", v) }
        ed.apply()
    }

    private fun loadTimers() {
        subjects.forEach { (code, _) -> subjectSeconds[code] = prefs.getLong("sec_$code", 0L) }
    }

    private fun ensureDefaultRevisionStages() {
        if (!prefs.contains("rev_stages")) prefs.edit().putString("rev_stages", "[0,1,7,30]").apply()
    }

    private fun ensureDefaultExam() {
        if (!prefs.contains("exams")) {
            val arr = JSONArray().put(JSONObject().apply {
                put("title", "CGL")
                put("date", "21/01/2027")
            })
            prefs.edit().putString("exams", arr.toString()).apply()
        }
    }
}
