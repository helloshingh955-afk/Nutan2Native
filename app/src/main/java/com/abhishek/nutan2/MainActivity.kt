package com.abhishek.nutan2

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Window
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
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
    private var showPlannerNotes = false
    private var showDateBoard = false
    private var boardOffsetDays = -5
    private var selectedCalDate = ""
    private var plannerFolderFilter = "ALL"
    private var plannerOffsetDays = 0
    private var searchQuery = ""
    private var activeTaskId: Long = -1L

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timerDisplay: TextView
    private lateinit var btnStart: TextView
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
                saveDailySeconds(studyDayKey(), currentSubject, next)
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
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            try {
                java.io.File(getExternalFilesDir(null), "crash_log.txt").writeText(e.stackTraceToString())
            } catch (_: Exception) {}
        }
        // onCreateCrashGuard
        setContentView(R.layout.activity_main)

        check5AMAutoReset()
        scheduleWeeklyBackup()

        selectedDate = studyDayKey()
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

        // Top X pill opens Backup / Restore / Settings menu
        extraPill.setOnClickListener { showUtilityMenu() }
        findViewById<TextView>(R.id.btnHeaderSettings)?.setOnClickListener { showSettingsDialog() }
        findViewById<TextView>(R.id.btnHeaderBackup)?.setOnClickListener { showUtilityMenu() }

        setupSubjectRow()
        setupTabs()

        btnStart.setOnClickListener {
            isRunning = !isRunning
            btnStart.text = if (isRunning) "Pause" else "Start"
            btnStart.setBackgroundColor(Color.parseColor(if (isRunning) "#D63031" else "#00B894"))
            toggleForegroundService(isRunning)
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

    // ==================== #9: 5AM Study-Day Auto-Reset ====================


    private fun makePill(label: String, bgHex: String, textHex: String = "#FFFFFF", onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(textHex))
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = roundedBg(bgHex, null, 10f, 0)
            setPadding(10, 18, 10, 18)
            setOnClickListener { onClick() }
        }
    }

    private fun syncTaskTimeToCalendar(obj: JSONObject, isNowDone: Boolean) {
        val secs = obj.optLong("secs", 0L)
        if (secs <= 0L) return
        val dateKey = obj.optString("date", studyDayKey())
        val sub = obj.optString("sub", "M")
        val alreadySynced = obj.optBoolean("syncedToCal", false)
        val dayKey = "day_${dateKey}_$sub"
        val curDaySecs = prefs.getLong(dayKey, 0L)

        if (isNowDone && !alreadySynced) {
            prefs.edit().putLong(dayKey, curDaySecs + secs).apply()
            if (dateKey == studyDayKey()) {
                val nextSub = (subjectSeconds[sub] ?: 0L) + secs
                subjectSeconds[sub] = nextSub
                saveTimers()
                setupSubjectRow()
            }
            obj.put("syncedToCal", true)
        } else if (!isNowDone && alreadySynced) {
            prefs.edit().putLong(dayKey, maxOf(0L, curDaySecs - secs)).apply()
            if (dateKey == studyDayKey()) {
                val nextSub = maxOf(0L, (subjectSeconds[sub] ?: 0L) - secs)
                subjectSeconds[sub] = nextSub
                saveTimers()
                setupSubjectRow()
            }
            obj.put("syncedToCal", false)
        }
    }

    private fun roundedBg(fillHex: String, strokeHex: String? = null, radiusDp: Float = 12f, strokePx: Int = 3): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) setStroke(strokePx, Color.parseColor(strokeHex))
        }
    }

    private fun studyDayKey(): String {
        val resetHour = prefs.getInt("reset_hour", 5)
        val cal = Calendar.getInstance()
        if (cal.get(Calendar.HOUR_OF_DAY) < resetHour) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return dateFmt.format(cal.time)
    }

    private fun check5AMAutoReset() {
        val today = studyDayKey()
        val last = prefs.getString("last_study_day", today)
        if (last != today) {
            val ed = prefs.edit()
            subjects.forEach { (code, _) -> ed.putLong("sec_$code", 0L) }
            ed.putString("last_study_day", today)
            ed.apply()
        } else if (!prefs.contains("last_study_day")) {
            prefs.edit().putString("last_study_day", today).apply()
        }
    }

    // ==================== #6: Foreground Service Helper ====================
    private fun toggleForegroundService(start: Boolean) {
        val intent = Intent(this, TimerForegroundService::class.java).apply {
            action = if (start) "START" else "STOP"
            putExtra("sub", currentSubject)
        }
        try {
            if (start) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching { startForegroundService(intent) }.onFailure { Toast.makeText(this, "Service guarded", Toast.LENGTH_SHORT).show() }
                else runCatching { startService(intent) }.onFailure { Toast.makeText(this, "Service guarded", Toast.LENGTH_SHORT).show() }
            } else {
                runCatching { startService(intent) }.onFailure { Toast.makeText(this, "Service guarded", Toast.LENGTH_SHORT).show() }
            }
        } catch (_: Exception) {}
    }

    // ==================== #7: Task Alarm Helper ====================
    private fun scheduleTaskAlarm(title: String, sub: String, minutesFromNow: Int) {
        if (minutesFromNow <= 0) return
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, TaskAlarmReceiver::class.java).apply {
            putExtra("title", title)
            putExtra("sub", sub)
        }
        val pi = PendingIntent.getBroadcast(
            this, (System.currentTimeMillis() % 100000).toInt(),
            intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val triggerAt = System.currentTimeMillis() + minutesFromNow * 60_000L
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } catch (_: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    // ==================== #10: Weekly Auto-Backup Override ====================
    private fun scheduleWeeklyBackup() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, WeeklyBackupReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            this, 9001, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val interval = AlarmManager.INTERVAL_DAY * 7
        val last = prefs.getLong("last_backup_ts", 0L)
        if (System.currentTimeMillis() - last > interval) {
            try { WeeklyBackupReceiver.performOverrideBackup(this) } catch (_: Exception) {}
        }
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + interval,
            interval,
            pi
        )
    }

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
            val tv = TextView(this).apply {
                val mins = (subjectSeconds[code] ?: 0L) / 60L
                text = "$code\n${mins}m"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(0, 14, 0, 14)
                background = if (code == currentSubject) roundedBg(subColors[code] ?: "#6C5CE7", "#FFFFFF", 10f, 3) else roundedBg("#1B2036", "#2A3150", 10f, 2)
                setOnClickListener {
                    currentSubject = code
                    badge.text = code
                    nameTv.text = name
                    timerDisplay.text = NativeEngine.formatTime(subjectSeconds[code] ?: 0L)
                    setupSubjectRow()
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(3, 0, 3, 0) }
            row.addView(tv, lp)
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
            findViewById<TextView>(id).setOnClickListener {
                activeTab = name
                tabs.keys.forEach { tid ->
                    findViewById<TextView>(tid).setTextColor(
                        if (tid == id) Color.parseColor("#6C5CE7") else Color.parseColor("#8A92B2")
                    )
                }
                renderTab()
            }
        }
    }

    private fun renderTab() {
        try {
            container.removeAllViews()
            when (activeTab) {
                "TASKS" -> renderTasksView()
                "TS" -> renderTSView()
                "CAL" -> renderCalendarView()
                "EXAM" -> renderCountdownView()
                "SYLL" -> renderSyllabusView()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Tab Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ==================== 1. TASKS TAB (FIFO + #3 Recurring + #4 Overdue Reschedule) ====================
    private fun renderTasksView() {
        container.removeAllViews()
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
                background = if (dStr == selectedDate) roundedBg("#6C5CE7", "#A29BFE", 12f, 2) else roundedBg("#15192B", "#232945", 12f, 2)
                setOnClickListener {
                    selectedDate = dStr
                    taskFilter = "TODAY"
                    renderTasksView()
                }
            }
            b.setPadding(0, 0, 0, 0); b.minHeight = 0; b.minimumHeight = 0; dateRow.addView(b, LinearLayout.LayoutParams(98, 96).apply { setMargins(4, 0, 4, 0) })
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
                background = if (taskFilter == k) roundedBg("#6C5CE7", null, 18f, 0) else roundedBg("#1B2036", "#2A3150", 18f, 2)
                setOnClickListener { taskFilter = k; renderTasksView() }
            }
            fb.setPadding(0, 0, 0, 0); fb.minHeight = 0; fb.minimumHeight = 0; fRow.addView(fb, LinearLayout.LayoutParams(0, 96, 1f).apply { setMargins(4, 0, 4, 0) })
        }
        val addBtn = Button(this).apply {
            text = "+ Add"
            textSize = 11f
            setAllCaps(false)
            setBackgroundResource(R.drawable.bg_btn_gradient)
            setTextColor(Color.WHITE)
            setOnClickListener { showAddTaskDialog() }
        }
        addBtn.setPadding(0, 0, 0, 0); addBtn.minHeight = 0; addBtn.minimumHeight = 0; fRow.addView(addBtn, LinearLayout.LayoutParams(0, 96, 1f).apply { setMargins(4, 0, 4, 0) })
        root.addView(fRow)

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arr = runCatching { JSONArray(prefs.getString("tasks", "[]") ?: "[]") }.getOrDefault(JSONArray())
        val today = studyDayKey()

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val title = obj.getString("title")
            val date = obj.getString("date")
            val done = obj.optBoolean("done", false)
            val sub = obj.getString("sub")
            val tid = obj.getLong("ts")
            val secs = obj.optLong("secs", 0L)
            val recur = obj.optString("recur", "None")

            if (searchQuery.isNotEmpty() && !title.lowercase().contains(searchQuery)) continue
            val isMissed = !done && date < today
            val show = when (taskFilter) {
                "TODAY" -> date == selectedDate || (recur == "Daily" && selectedDate >= date)
                "MISSED" -> isMissed
                else -> true
            }
            if (!show) continue

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#15192B", "#262D4A", 14f, 2)
                setPadding(12, 14, 12, 14)
            }

            // Up/Down Reorder
            val mvCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            mvCol.addView(TextView(this).apply {
                text = "▲"; setTextColor(Color.parseColor("#8A92B2")); textSize = 11f
                setPadding(8, 2, 8, 2)
                setOnClickListener { if (i > 0) swapTasks(arr, i, i - 1) }
            })
            mvCol.addView(TextView(this).apply {
                text = "▼"; setTextColor(Color.parseColor("#8A92B2")); textSize = 11f
                setPadding(8, 2, 8, 2)
                setOnClickListener { if (i < arr.length() - 1) swapTasks(arr, i, i + 1) }
            })
            card.addView(mvCol)

            // Checkbox
            val cb = CheckBox(this).apply {
                isChecked = done
                setOnCheckedChangeListener { _, checked ->
                    obj.put("done", checked)
                    syncTaskTimeToCalendar(obj, checked)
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
                background = roundedBg(subColors[sub] ?: "#6C5CE7", null, 8f, 0)
                setPadding(14, 6, 14, 6)
            }
            card.addView(badge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(6, 0, 12, 0) })

            // Title & Meta
            val tv = TextView(this).apply {
                val mins = secs / 60
                val recurTag = if (recur != "None") " • ↻$recur" else ""
                text = "$title\n${String.format("%02d:%02d", mins / 60, mins % 60)} • $date$recurTag"
                setTextColor(if (done) Color.parseColor("#8A92B2") else Color.WHITE)
                textSize = 13f
                if (done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                setOnClickListener { showEditTaskDialog(arr, i) }
            }
            card.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            // #4 Overdue Quick Reschedule button
            if (isMissed) {
                val mvToday = Button(this).apply {
                    text = "Today"
                    textSize = 9f
                    setAllCaps(false)
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#F59E0B"))
                    setOnClickListener {
                        obj.put("date", today)
                        prefs.edit().putString("tasks", arr.toString()).apply()
                        renderTasksView()
                    }
                }
                card.addView(mvToday, LinearLayout.LayoutParams(118, 82).apply { setMargins(4, 0, 4, 0) })
            }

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
                        toggleForegroundService(false)
                    } else {
                        currentSubject = sub; activeTaskId = tid; isRunning = true; btnStart.text = "Pause"
                        toggleForegroundService(true)
                        setupSubjectRow()
                    }
                    renderTasksView()
                }
            }
            card.addView(playBtn, LinearLayout.LayoutParams(90, 82).apply { setMargins(4, 0, 4, 0) })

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
            card.addView(delBtn, LinearLayout.LayoutParams(78, 82))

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
        val arr = runCatching { JSONArray(prefs.getString("tasks", "[]") ?: "[]") }.getOrDefault(JSONArray())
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
        showModernTaskModal(null, -1)
    }

    private fun showEditTaskDialog(arr: JSONArray, idx: Int) {
        showModernTaskModal(arr, idx)
    }

    private fun showModernTaskModal(editArr: JSONArray?, editIdx: Int) {
        val isEdit = editArr != null && editIdx >= 0
        val existing = if (isEdit) editArr!!.getJSONObject(editIdx) else null
        var modalSub = existing?.optString("sub", currentSubject) ?: currentSubject
        var modalRecur = existing?.optString("recur", "None") ?: "None"
        var modalRev = existing?.optBoolean("rev", false) ?: false

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_modal)
            setPadding(44, 40, 44, 44)
        }

        // Header Row: Title + Close (X)
        val hdr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(TextView(this).apply {
            text = if (isEdit) "EDIT STUDY TASK" else "ADD STUDY TASK"
            setTextColor(Color.parseColor("#D6DCFA")); textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        hdr.addView(TextView(this).apply {
            text = "✕"; setTextColor(Color.parseColor("#A0A8C8")); textSize = 14f; gravity = Gravity.CENTER
            background = roundedBg("#1E243B", "#2E3656", 10f, 2)
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(82, 82))
        card.addView(hdr)

        // Glowing Title Input
        val titleIn = EditText(this).apply {
            hint = "Task title (e.g. Math video 1.5hr)..."
            setText(existing?.optString("title", "") ?: "")
            setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#6B7394"))
            textSize = 14f; setBackgroundResource(R.drawable.bg_input_glow)
            setPadding(32, 28, 32, 28)
        }
        card.addView(titleIn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 28, 0, 24) })

        // Colorful Subject Selector Row (M E R G K C O)
        val subRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modalSubs = listOf("M", "E", "R", "G", "K", "C", "O")
        val subViews = mutableListOf<TextView>()
        fun refreshSubBtns() {
            modalSubs.forEachIndexed { idx, code ->
                val active = code == modalSub
                subViews[idx].background = if (active) roundedBg(subColors[code] ?: "#3B82F6", "#FFFFFF", 10f, 4)
                else roundedBg("#1B2036", "#2A3150", 10f, 2)
            }
        }
        modalSubs.forEach { code ->
            val tv = TextView(this).apply {
                text = code; textSize = 13f; gravity = Gravity.CENTER
                setTextColor(Color.WHITE); setTypeface(null, android.graphics.Typeface.BOLD)
                setOnClickListener { modalSub = code; refreshSubBtns() }
            }
            subViews.add(tv)
            subRow.addView(tv, LinearLayout.LayoutParams(0, 102, 1f).apply { setMargins(6, 0, 6, 0) })
        }
        refreshSubBtns()
        card.addView(subRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 24) })

        // Row: Reminder Mins + Date
        val midRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val alarmIn = EditText(this).apply {
            hint = "Mins (opt)"; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#6B7394"))
            textSize = 13f; setBackgroundResource(R.drawable.bg_input_dark); setPadding(26, 24, 26, 24)
        }
        val dateIn = EditText(this).apply {
            setText(existing?.optString("date", selectedDate) ?: selectedDate)
            setTextColor(Color.WHITE); textSize = 13f; setBackgroundResource(R.drawable.bg_input_dark); setPadding(26, 24, 26, 24)
        }
        midRow.addView(alarmIn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { setMargins(0, 0, 12, 0) })
        midRow.addView(dateIn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f))
        card.addView(midRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 20) })

        // Logged Time on Task (Mins) manual edit row
        val loggedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_input_dark); setPadding(26, 16, 20, 16)
        }
        loggedRow.addView(TextView(this).apply {
            text = "Logged Time on Task (Mins):"
            setTextColor(Color.parseColor("#A0A8C8")); textSize = 12f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val loggedMinsIn = EditText(this).apply {
            val curMins = (existing?.optLong("secs", 0L) ?: 0L) / 60L
            setText(curMins.toString())
            setTextColor(Color.parseColor("#00B894")); textSize = 13f; gravity = Gravity.END
            background = roundedBg("#0B0E18", "#252C48", 10f, 2)
            setPadding(24, 12, 24, 12)
        }
        loggedRow.addView(loggedMinsIn, LinearLayout.LayoutParams(160, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(loggedRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 18) })

        // Row: Revision ON/OFF + Free Time Indicator
        val revFreeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val revToggle = TextView(this).apply {
            text = if (modalRev) "M  Revision   ON" else "M  Revision   OFF"
            setTextColor(if (modalRev) Color.parseColor("#00B894") else Color.parseColor("#A0A8C8"))
            textSize = 12f; gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_input_dark); setPadding(24, 22, 24, 22)
            setOnClickListener {
                modalRev = !modalRev
                text = if (modalRev) "M  Revision   ON" else "M  Revision   OFF"
                setTextColor(if (modalRev) Color.parseColor("#00B894") else Color.parseColor("#A0A8C8"))
            }
        }
        val targetHrs = prefs.getInt("daily_target_hrs", 8)
        val studiedMins = getDailyTotalSeconds(studyDayKey()) / 60L
        val freeMins = maxOf(0L, targetHrs * 60L - studiedMins)
        val freeBox = TextView(this).apply {
            text = "Today (${freeMins / 60}h ${freeMins % 60}m free)"
            setTextColor(Color.parseColor("#D6DCFA")); textSize = 11f; gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_input_dark); setPadding(18, 22, 18, 22)
        }
        revFreeRow.addView(revToggle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 10, 0) })
        revFreeRow.addView(freeBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(revFreeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 18) })

        // Custom Revision Days input (e.g. 1,3,7,15)
        val customRevIn = EditText(this).apply {
            hint = "Custom revision days (e.g. 1,3,7,15) — optional"
            setText(existing?.optString("customRev", "") ?: "")
            setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#6B7394"))
            textSize = 12f; setBackgroundResource(R.drawable.bg_input_dark)
            setPadding(26, 22, 26, 22)
        }
        card.addView(customRevIn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 18) })

        // Repeat Toggle Pill
        val recurPill = TextView(this).apply {
            text = "↻ Repeat: $modalRecur  (Tap to change)"
            setTextColor(Color.parseColor("#A29BFE")); textSize = 12f
            setBackgroundResource(R.drawable.bg_input_dark); setPadding(28, 22, 28, 22)
            setOnClickListener {
                modalRecur = when (modalRecur) {
                    "None" -> "Daily"
                    "Daily" -> "Weekly"
                    else -> "None"
                }
                text = "↻ Repeat: $modalRecur  (Tap to change)"
            }
        }
        card.addView(recurPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 28) })

        // Gradient Submit Button
        val saveBtn = TextView(this).apply {
            text = if (isEdit) "Update Task" else "Add Task"
            textSize = 15f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_btn_gradient)
            setPadding(0, 30, 0, 30)
            setOnClickListener {
                val txt = titleIn.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val dVal = dateIn.text.toString().trim().ifEmpty { selectedDate }
                    if (isEdit) {
                        existing!!.put("title", txt)
                        existing.put("sub", modalSub)
                        existing.put("date", dVal)
                        existing.put("recur", modalRecur)
                        val cRev = customRevIn.text.toString().trim()
                        existing.put("customRev", cRev)
                        existing.put("rev", modalRev || cRev.isNotEmpty())
                        val mVal = loggedMinsIn.text.toString().trim().toLongOrNull() ?: 0L
                        val wasDone = existing.optBoolean("done", false)
                        if (wasDone) syncTaskTimeToCalendar(existing, false)
                        existing.put("secs", maxOf(0L, mVal * 60L))
                        if (wasDone) syncTaskTimeToCalendar(existing, true)
                        prefs.edit().putString("tasks", editArr!!.toString()).apply()
                    } else {
                        val arr = runCatching { JSONArray(prefs.getString("tasks", "[]") ?: "[]") }.getOrDefault(JSONArray())
                        arr.put(JSONObject().apply {
                            put("sub", modalSub)
                            put("title", txt)
                            put("ts", System.currentTimeMillis())
                            put("date", dVal)
                            put("done", false)
                            put("secs", maxOf(0L, (loggedMinsIn.text.toString().trim().toLongOrNull() ?: 0L) * 60L))
                            val cRev = customRevIn.text.toString().trim()
                            put("recur", modalRecur)
                            put("customRev", cRev)
                            put("rev", modalRev || cRev.isNotEmpty())
                        })
                        prefs.edit().putString("tasks", arr.toString()).apply()
                    }
                    val mins = alarmIn.text.toString().trim().toIntOrNull() ?: 0
                    if (mins > 0) scheduleTaskAlarm(txt, modalSub, mins)
                    dialog.dismiss()
                    renderTasksView()
                }
            }
        }
        card.addView(saveBtn)

        dialog.setContentView(card)
        val width = (resources.displayMetrics.widthPixels * 0.92).toInt()
        dialog.window?.setLayout(width, LinearLayout.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    // ==================== 2. T/S TAB (Standalone Multi-Timers + #8 Habit Tracker) ====================
    private fun renderTSView() {
        container.removeAllViews()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Standalone Timers
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val hhmm = EditText(this).apply { hint = "0659"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); textSize = 13f }
        val label = EditText(this).apply { hint = "Label..."; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); textSize = 13f }
        val createBtn = Button(this).apply {
            text = "+ Timer"; textSize = 11f; setAllCaps(false)
            setBackgroundColor(Color.parseColor("#6C5CE7")); setTextColor(Color.WHITE)
            setOnClickListener {
                val secs = NativeEngine.parseHHMM(hhmm.text.toString().trim())
                val arr = JSONArray(prefs.getString("ts_timers", "[]"))
                arr.put(JSONObject().apply {
                    put("id", System.currentTimeMillis())
                    put("label", label.text.toString().trim().ifEmpty { if (secs > 0) "Timer" else "Stopwatch" })
                    put("isTimer", secs > 0); put("secs", secs); put("running", false)
                })
                prefs.edit().putString("ts_timers", arr.toString()).apply()
                renderTSView()
            }
        }
        row.addView(hhmm, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f))
        row.addView(createBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 96))
        root.addView(row)

        root.addView(makePill("24h Purge All", "#2A1B24", "#FF7675") {
            prefs.edit().putString("ts_timers", "[]").apply()
            renderTSView()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 8) })

        val arr = JSONArray(prefs.getString("ts_timers", "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#15192B", "#262D4A", 14f, 2); setPadding(20, 16, 20, 16)
            }
            card.addView(TextView(this).apply {
                text = "${o.getString("label")}\n${NativeEngine.formatTime(o.getLong("secs"))}"
                setTextColor(Color.WHITE); textSize = 15f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            card.addView(Button(this).apply {
                val run = o.getBoolean("running")
                text = if (run) "Pause" else "Start"; textSize = 11f; setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(if (run) "#D63031" else "#00B894"))
                setOnClickListener {
                    o.put("running", !run)
                    prefs.edit().putString("ts_timers", arr.toString()).apply()
                    renderTSView()
                }
            }, LinearLayout.LayoutParams(150, 84).apply { setMargins(6, 0, 6, 0) })

            card.addView(Button(this).apply {
                text = "✕"; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#472028"))
                setOnClickListener {
                    arr.remove(i); prefs.edit().putString("ts_timers", arr.toString()).apply()
                    renderTSView()
                }
            }, LinearLayout.LayoutParams(84, 84))
            root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 0) })
        }

        // #8 Daily Habits + Streak Counter
        root.addView(TextView(this).apply {
            text = "\nDaily Habits & Streaks"
            setTextColor(Color.WHITE); textSize = 15f; setPadding(6, 16, 6, 6)
        })
        val addHabitBtn = Button(this).apply {
            text = "+ Add Habit"; textSize = 11f; setAllCaps(false)
            setBackgroundColor(Color.parseColor("#00B894")); setTextColor(Color.WHITE)
            setOnClickListener { showAddHabitDialog() }
        }
        root.addView(addHabitBtn)

        val hArr = JSONArray(prefs.getString("habits", "[]"))
        val today = studyDayKey()
        for (i in 0 until hArr.length()) {
            val h = hArr.getJSONObject(i)
            val streak = h.optInt("streak", 0)
            val lastDone = h.optString("lastDone", "")
            val doneToday = lastDone == today
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#15192B", "#262D4A", 14f, 2); setPadding(20, 14, 20, 14)
            }
            card.addView(TextView(this).apply {
                text = "${h.getString("name")}  •  🔥 $streak days"
                setTextColor(Color.WHITE); textSize = 13f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(Button(this).apply {
                text = if (doneToday) "Done" else "Check"; textSize = 10f; setAllCaps(false)
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(if (doneToday) "#00B894" else "#6C5CE7"))
                setOnClickListener {
                    if (!doneToday) {
                        h.put("streak", streak + 1)
                        h.put("lastDone", today)
                        prefs.edit().putString("habits", hArr.toString()).apply()
                        renderTSView()
                    }
                }
            }, LinearLayout.LayoutParams(140, 80))
            root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 0) })
        }

        scroll.addView(root)
        container.addView(scroll)
    }

    private fun showAddHabitDialog() {
        val input = EditText(this).apply { hint = "Habit (e.g. Typing, Vocab, Exercise)" }
        AlertDialog.Builder(this)
            .setTitle("Add Daily Habit")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    val arr = JSONArray(prefs.getString("habits", "[]"))
                    arr.put(JSONObject().apply { put("name", txt); put("streak", 0); put("lastDone", "") })
                    prefs.edit().putString("habits", arr.toString()).apply()
                    renderTSView()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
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

    // ==================== 3. CALENDAR TAB ====================
    private fun renderCalendarView() {
        container.removeAllViews()
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, 8) }
        modeRow.addView(makePill("Heatmap", if (!showDateBoard) "#6C5CE7" else "#1E2238") {
            showDateBoard = false; renderCalendarView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 6, 0) })
        modeRow.addView(makePill("Board (Dates →)", if (showDateBoard) "#6C5CE7" else "#1E2238") {
            showDateBoard = true; renderCalendarView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(6, 0, 0, 0) })
        outer.addView(modeRow)
        if (showDateBoard) {
            renderHorizontalDateBoard(outer)
            container.addView(outer)
            return
        }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 4, 4, 24) }

        val cal = Calendar.getInstance()
        val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time)
        root.addView(TextView(this).apply {
            text = "Study Heatmap • $monthTitle"
            setTextColor(Color.WHITE); textSize = 15f; setPadding(8, 8, 8, 12)
        })

        val grid = GridLayout(this).apply { columnCount = 7 }
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val ym = SimpleDateFormat("/MM/yyyy", Locale.getDefault()).format(cal.time)
        for (d in 1..maxDay) {
            val key = String.format("%02d%s", d, ym)
            val secs = getDailyTotalSeconds(key)
            val lvl = NativeEngine.heatmapLevel(secs)
            val bg = when (lvl) {
                4 -> "#F1C40F"; 3 -> "#00B894"; 2 -> "#00897B"; 1 -> "#1E4D45"; else -> "#171A2B"
            }
            val hasRev = getScheduledRevisionsForDate(key).isNotEmpty()
            val dot = if (hasRev) " •" else ""
            val cell = TextView(this).apply {
                text = if (secs > 0) "$d$dot\n${String.format("%.1fh", secs / 3600.0)}" else "$d$dot\n-"
                textSize = 10f; gravity = Gravity.CENTER
                setTextColor(if (lvl == 4) Color.BLACK else if (hasRev) Color.parseColor("#C4B5FD") else Color.WHITE)
                background = roundedBg(bg, if (key == selectedCalDate) "#A29BFE" else null, 8f, 3)
                setPadding(4, 10, 4, 10)
                setOnClickListener { selectedCalDate = key; renderCalendarView() }
            }
            grid.addView(cell, GridLayout.LayoutParams().apply {
                width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(3, 3, 3, 3)
            })
        }
        root.addView(grid)

        // Selected Date Scheduled Revisions Box
        val activeCalDay = selectedCalDate.ifEmpty { studyDayKey() }
        val revList = getScheduledRevisionsForDate(activeCalDay)
        val dayStudiedM = getDailyTotalSeconds(activeCalDay) / 60L
        val revBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.bg_card); setPadding(20, 16, 20, 16)
        }
        revBox.addView(TextView(this).apply {
            text = "Date: $activeCalDay   •   ${dayStudiedM}m studied"
            setTextColor(Color.parseColor("#00B894")); textSize = 12f
        })
        revBox.addView(TextView(this).apply {
            text = if (revList.isEmpty()) "No spaced revisions scheduled on this date."
            else "Scheduled Revisions:\n• " + revList.joinToString("\n• ")
            setTextColor(Color.parseColor("#D6DCFA")); textSize = 11f; setPadding(0, 6, 0, 0)
        })
        root.addView(revBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 12, 0, 4) })

        // Interactive Spaced Revision Model (Tap tag to remove, + Stage to add)
        root.addView(TextView(this).apply {
            text = "\nSpaced Revision Model (Tap tag to remove)"
            setTextColor(Color.WHITE); textSize = 14f; setPadding(8, 12, 8, 8)
        })
        val revArr = JSONArray(prefs.getString("rev_stages", "[0,1,7,30]"))
        val revScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val revRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until revArr.length()) {
            revRow.addView(TextView(this).apply {
                text = "#${i + 1} Day +${revArr.getInt(i)} ✕"
                setTextColor(Color.WHITE); textSize = 11f
                setBackgroundResource(R.drawable.bg_pill_dark); setPadding(18, 12, 18, 12)
                setOnClickListener {
                    revArr.remove(i)
                    prefs.edit().putString("rev_stages", revArr.toString()).apply()
                    renderCalendarView()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(6, 0, 6, 0) })
        }
        revRow.addView(TextView(this).apply {
            text = "+ Stage"
            setTextColor(Color.WHITE); textSize = 11f
            setBackgroundResource(R.drawable.bg_pill_purple); setPadding(20, 12, 20, 12)
            setOnClickListener {
                val input = EditText(this@MainActivity).apply { hint = "Day offset (e.g. 14)" }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Add Revision Stage")
                    .setView(input)
                    .setPositiveButton("Add") { _, _ ->
                        val v = input.text.toString().trim().toIntOrNull()
                        if (v != null && v >= 0) {
                            revArr.put(v)
                            prefs.edit().putString("rev_stages", revArr.toString()).apply()
                            renderCalendarView()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(6, 0, 6, 0) })
        revScroll.addView(revRow)
        root.addView(revScroll)

        // Weekly & Monthly Study Comparison Card
        val weekSecs = sumDaysRange(0, 6)
        val lastWeekSecs = sumDaysRange(7, 13)
        val monthSecs = sumDaysRange(0, 29)
        val diffWeekHrs = (weekSecs - lastWeekSecs) / 3600.0
        val cmpRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 16, 0, 6) }
        val wCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.bg_card); setPadding(20, 16, 20, 16)
        }
        wCard.addView(TextView(this).apply { text = "This Week"; setTextColor(Color.parseColor("#8A92B2")); textSize = 11f })
        wCard.addView(TextView(this).apply { text = String.format("%.1f hrs", weekSecs / 3600.0); setTextColor(Color.WHITE); textSize = 16f })
        wCard.addView(TextView(this).apply {
            text = String.format("%+.1fh vs last", diffWeekHrs)
            setTextColor(Color.parseColor(if (diffWeekHrs >= 0) "#00B894" else "#FF7675")); textSize = 10f
        })
        val mCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.bg_card); setPadding(20, 16, 20, 16)
        }
        mCard.addView(TextView(this).apply { text = "This Month"; setTextColor(Color.parseColor("#8A92B2")); textSize = 11f })
        mCard.addView(TextView(this).apply { text = String.format("%.1f hrs", monthSecs / 3600.0); setTextColor(Color.WHITE); textSize = 16f })
        mCard.addView(TextView(this).apply { text = "Last 30 days"; setTextColor(Color.parseColor("#00B894")); textSize = 10f })
        cmpRow.addView(wCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 0, 4, 0) })
        cmpRow.addView(mCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 0, 4, 0) })
        root.addView(cmpRow)

        root.addView(TextView(this).apply {
            text = "\nSubject-Wise Total Study"
            setTextColor(Color.WHITE); textSize = 15f; setPadding(8, 16, 8, 8)
        })
        val maxSec = maxOf(60L, subjects.filter { it.first != "X" }.maxOf { subjectSeconds[it.first] ?: 0L })
        subjects.filter { it.first != "X" }.forEach { (code, name) ->
            val s = subjectSeconds[code] ?: 0L
            root.addView(TextView(this).apply {
                text = String.format("[%s] %s — %.1fh", code, name, s / 3600.0)
                setTextColor(Color.WHITE); textSize = 12f; setPadding(8, 8, 8, 2)
            })
            root.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = ((s * 100) / maxSec).toInt()
            })
        }

        scroll.addView(root)
        outer.addView(scroll)
        container.addView(outer)
    }

    // ==================== HORIZONTAL CONTINUOUS DATE BOARD (HISTORY + FUTURE) ====================
    private fun renderHorizontalDateBoard(outer: LinearLayout) {
        // Simple navigation bar: History (-15d) | Today | Future (+15d)
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 8)
        }
        navRow.addView(makePill("◀ -15d History", "#1E2238") {
            boardOffsetDays -= 15; renderCalendarView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 4, 0) })
        navRow.addView(makePill("Today", "#6C5CE7") {
            boardOffsetDays = -5; renderCalendarView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f).apply { setMargins(4, 0, 4, 0) })
        navRow.addView(makePill("+15d Future ▶", "#1E2238") {
            boardOffsetDays += 15; renderCalendarView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 0, 0, 0) })
        outer.addView(navRow)

        val hScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true }
        val columnsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(4, 4, 4, 16) }

        val arr = runCatching { JSONArray(prefs.getString("tasks", "[]") ?: "[]") }.getOrDefault(JSONArray())
        val todayStr = studyDayKey()
        val todayDate = try { dateFmt.parse(todayStr) } catch (_: Exception) { Date() }
        val headerFmt = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())

        // Render 15-day window starting from boardOffsetDays (superfast, 0 lag)
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, boardOffsetDays)

        val grouped = HashMap<String, MutableList<Pair<Int, JSONObject>>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val d = o.optString("date", todayStr)
            grouped.getOrPut(d) { mutableListOf() }.add(i to o)
        }

        for (dayIdx in 0..14) {
            val dKey = dateFmt.format(cal.time)
            val dLabel = headerFmt.format(cal.time)
            val isToday = dKey == todayStr
            val isPast = try { (dateFmt.parse(dKey)?.before(todayDate)) == true } catch (_: Exception) { false }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#121524"))
                setPadding(10, 10, 10, 10)
            }
            col.addView(TextView(this).apply {
                text = if (isToday) "$dLabel (Today)" else dLabel
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setBackgroundColor(Color.parseColor(if (isToday) "#6C5CE7" else "#23273E"))
                setPadding(10, 14, 10, 14)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 0, 0, 8)
            })

            val vScroll = ScrollView(this)
            val taskList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

            val dayTasks = grouped[dKey] ?: emptyList()
            for ((_, obj) in dayTasks) {
                val done = obj.optBoolean("done", false)
                val title = obj.optString("title", "")
                val sub = obj.optString("sub", "M")
                if (searchQuery.isNotEmpty() && !title.lowercase().contains(searchQuery)) continue

                val bgColor = when {
                    done -> "#1A3A2E"   // Halka Green (Done)
                    isPast -> "#361E24" // Halka Red (Past Incomplete)
                    else -> "#1C2035"   // Dark (Today / Future)
                }

                val card = TextView(this).apply {
                    text = "[$sub] $title"
                    textSize = 12f
                    setTextColor(if (done) Color.parseColor("#A7F3D0") else if (isPast) Color.parseColor("#FECACA") else Color.WHITE)
                    if (done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    setBackgroundColor(Color.parseColor(bgColor))
                    setPadding(16, 16, 16, 16)
                    setOnClickListener {
                        val nowDone = !done
                        obj.put("done", nowDone)
                        syncTaskTimeToCalendar(obj, nowDone)
                        prefs.edit().putString("tasks", arr.toString()).apply()
                        renderCalendarView()
                    }
                }
                taskList.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, 0, 8)
                })
            }

            taskList.addView(Button(this).apply {
                text = "+ Add Task"
                textSize = 11f
                setAllCaps(false)
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#00B894"))
                setOnClickListener {
                    val input = EditText(this@MainActivity).apply { hint = "Task for $dLabel..." }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Add Task • $dLabel")
                        .setView(input)
                        .setPositiveButton("Add") { _, _ ->
                            val txt = input.text.toString().trim()
                            if (txt.isNotEmpty()) {
                                val latest = runCatching { JSONArray(prefs.getString("tasks", "[]") ?: "[]") }.getOrDefault(JSONArray())
                                latest.put(JSONObject().apply {
                                    put("sub", currentSubject)
                                    put("title", txt)
                                    put("ts", System.currentTimeMillis())
                                    put("date", dKey)
                                    put("done", false)
                                    put("secs", 0L)
                                    put("recur", "None")
                                })
                                prefs.edit().putString("tasks", latest.toString()).apply()
                                renderCalendarView()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 6, 0, 12) })

            vScroll.addView(taskList)
            col.addView(vScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            columnsRow.addView(col, LinearLayout.LayoutParams(420, LinearLayout.LayoutParams.MATCH_PARENT).apply {
                setMargins(6, 0, 6, 0)
            })
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        hScroll.addView(columnsRow)
        outer.addView(hScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // ==================== 4. COUNTDOWN TAB ====================
    private fun renderCountdownView() {
        container.removeAllViews()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dailyTarget = prefs.getInt("daily_target_hrs", 8)

        root.addView(Button(this).apply {
            text = "+ Add Exam Target"; setAllCaps(false)
            setBackgroundColor(Color.parseColor("#6C5CE7")); setTextColor(Color.WHITE)
            setOnClickListener { showAddExamDialog() }
        })

        val arr = JSONArray(prefs.getString("exams", "[]"))
        var firstDaysLeft = 26
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val daysLeft = computeDaysLeft(o.getString("date"))
            if (i == 0) firstDaysLeft = daysLeft
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#5B46E8")); setPadding(24, 24, 24, 24)
            }
            card.addView(TextView(this).apply {
                text = "${o.getString("title")}  •  ${o.getString("date")}"
                setTextColor(Color.WHITE); textSize = 14f
            })
            card.addView(TextView(this).apply {
                text = "$daysLeft Days Left  •  At ${dailyTarget}h/day = ${daysLeft * dailyTarget} Hrs"
                setTextColor(Color.WHITE); textSize = 18f; setPadding(0, 6, 0, 0)
            })
            root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 12, 0, 0) })
        }

        root.addView(TextView(this).apply {
            text = "\nSubject-Wise Projection (x $firstDaysLeft days)"
            setTextColor(Color.WHITE); textSize = 14f; setPadding(6, 12, 6, 6)
        })
        subjects.filter { it.first != "X" }.forEach { (code, name) ->
            val projHrs = NativeEngine.projectHours(subjectSeconds[code] ?: 0L, firstDaysLeft)
            root.addView(TextView(this).apply {
                text = String.format("[%s] %-10s  →  %.1fh projected", code, name, projHrs)
                setTextColor(Color.WHITE); background = roundedBg("#15192B", "#262D4A", 14f, 2); setPadding(20, 14, 20, 14)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 6, 0, 0) })
        }

        scroll.addView(root)
        container.addView(scroll)
    }

    private fun computeDaysLeft(ddmmyyyy: String): Int {
        return try {
            val target = dateFmt.parse(ddmmyyyy) ?: return 0
            maxOf(0, ((target.time - System.currentTimeMillis()) / (1000L * 60 * 60 * 24)).toInt())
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

    // ==================== 5. SYLLABUS TAB ====================
    private fun renderSyllabusView() {
        container.removeAllViews()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, 8) }
        modeRow.addView(makePill("Syllabus Vault", if (!showPlannerNotes) "#6C5CE7" else "#1E2238") {
            showPlannerNotes = false; renderSyllabusView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 6, 0) })
        modeRow.addView(makePill("Planner Notes (Notion)", if (showPlannerNotes) "#6C5CE7" else "#1E2238") {
            showPlannerNotes = true; renderSyllabusView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(6, 0, 0, 0) })
        root.addView(modeRow)
        if (showPlannerNotes) { renderPlannerNotesView(root); container.addView(root); return }
        val pillRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("ALL", "M", "E", "R", "G", "K", "C", "O").forEach { code ->
            pillRow.addView(Button(this).apply {
                text = code; textSize = 10f; setTextColor(Color.WHITE)
                setBackgroundColor(if (syllabusFilter == code) Color.parseColor("#6C5CE7") else Color.parseColor("#23273E"))
                setOnClickListener { syllabusFilter = code; renderSyllabusView() }
            }, LinearLayout.LayoutParams(0, 82, 1f).apply { setMargins(2, 0, 2, 0) })
        }
        root.addView(pillRow)

        root.addView(Button(this).apply {
            text = "+ Add Syllabus Topic"; setAllCaps(false)
            setBackgroundColor(Color.parseColor("#00B894")); setTextColor(Color.WHITE)
            setOnClickListener { showAddSyllabusDialog() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 90).apply { setMargins(0, 8, 0, 8) })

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
            list.addView(TextView(this).apply {
                text = "[$sub] $title\n$note"
                setTextColor(Color.WHITE); background = roundedBg("#15192B", "#262D4A", 14f, 2); setPadding(22, 18, 22, 18)
                setOnClickListener { showEditSyllabusDialog(arr, i) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 8, 0, 0) })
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
                        put("sub", currentSubject); put("title", txt); put("note", "Tap to add Instructions, Source & Link")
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
                arr.remove(idx); prefs.edit().putString("syllabus", arr.toString()).apply()
                renderSyllabusView()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    
    // ==================== NOTION-STYLE FROZEN WHITE PLANNER TABLE ====================
    private fun getPlannerRows(): JSONArray {
        val raw = prefs.getString("planner_rows", null)
        if (raw != null) return JSONArray(raw)
        // Start with 8 clean empty rows so user can write their own timing/labels
        val def = JSONArray().apply {
            repeat(8) { put("") }
        }
        prefs.edit().putString("planner_rows", def.toString()).apply()
        return def
    }

    private fun renderPlannerNotesView(root: LinearLayout) {
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 6)
        }
        navRow.addView(makePill("◀ 14d", "#1E2238") {
            plannerOffsetDays -= 14; renderSyllabusView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 3, 0) })

        navRow.addView(makePill("Today", "#6C5CE7") {
            plannerOffsetDays = 0; renderSyllabusView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { setMargins(2, 0, 2, 0) })

        navRow.addView(makePill("14d ▶", "#1E2238") {
            plannerOffsetDays += 14; renderSyllabusView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(2, 0, 3, 0) })

        navRow.addView(makePill("+ Row", "#00B894") {
            val rows = getPlannerRows()
            rows.put("")
            prefs.edit().putString("planner_rows", rows.toString()).apply()
            renderSyllabusView()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { setMargins(2, 0, 0, 0) })
        root.addView(navRow)

        val rows = getPlannerRows()
        val gridObj = runCatching { JSONObject(prefs.getString("planner_grid", "{}") ?: "{}") }.getOrDefault(JSONObject())
        val statusObj = runCatching { JSONObject(prefs.getString("planner_status", "{}") ?: "{}") }.getOrDefault(JSONObject())
        val todayKey = studyDayKey()
        val todayDate = try { dateFmt.parse(todayKey) } catch (_: Exception) { Date() }
        val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
        val shortDateFmt = SimpleDateFormat("dd MMM", Locale.getDefault())

        val dates = mutableListOf<Triple<String, String, String>>()
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, plannerOffsetDays)
        for (idx in 0..13) {
            dates.add(Triple(dateFmt.format(cal.time), dayFmt.format(cal.time), shortDateFmt.format(cal.time)))
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        val d = resources.displayMetrics.density
        val timeColW = (84 * d).toInt()
        val dayColW = (114 * d).toInt()
        val hdrH = (44 * d).toInt()
        val rowH = (58 * d).toInt()

        var activeEditor: EditText? = null
        var activeBox: FrameLayout? = null
        var activeTv: TextView? = null
        var activeOnCommit: ((String) -> Unit)? = null

        var committing = false
        fun commitActive() {
            if (committing) return
            val ed = activeEditor ?: return
            committing = true
            val box = activeBox ?: return
            val tv = activeTv ?: return
            val cb = activeOnCommit
            val txt = ed.text.toString().trim()
            box.removeView(ed)
            tv.visibility = android.view.View.VISIBLE
            activeEditor = null; activeBox = null; activeTv = null; activeOnCommit = null
            committing = false
            cb?.invoke(txt)
        }

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager

        fun openInlineEdit(box: FrameLayout, tv: TextView, initial: String, onCommit: (String) -> Unit) {
            commitActive()
            tv.visibility = android.view.View.GONE
            val ed = EditText(this@MainActivity).apply {
                setText(initial)
                setSelection(text.length)
                textSize = 10f
                setTextColor(Color.parseColor("#0F172A"))
                isSingleLine = false
                maxLines = 4
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                gravity = Gravity.TOP or Gravity.START
                background = roundedBg("#FFFFFF", "#6C5CE7", 2f, 3)
                setPadding(6, 6, 6, 6)
                setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) commitActive() }
            }
            box.addView(ed, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            activeEditor = ed; activeBox = box; activeTv = tv; activeOnCommit = onCommit
            ed.requestFocus()
            ed.post { imm.showSoftInput(ed, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        }

        fun cellBgFor(cellKey: String, textVal: String, isPast: Boolean): GradientDrawable {
            val st = statusObj.optString(cellKey, "")
            return when {
                st == "done" -> roundedBg("#E6F9ED", "#86EFAC", 2f, 2)
                st == "missed" -> roundedBg("#FDECEC", "#FCA5A5", 2f, 2)
                isPast && textVal.isNotEmpty() -> roundedBg("#FFF1F2", "#FECDD3", 2f, 2)
                else -> roundedBg("#FFFFFF", "#CBD5E1", 2f, 1)
            }
        }

        val vScroll = ScrollView(this).apply { setBackgroundColor(Color.WHITE) }
        val splitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        leftCol.addView(TextView(this).apply {
            text = "Time"
            textSize = 11f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#6B21A8"))
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = roundedBg("#F3E8FF", "#D8B4FE", 2f, 2)
        }, LinearLayout.LayoutParams(timeColW, hdrH))

        for (r in 0 until rows.length()) {
            val rowBox = FrameLayout(this)
            val rowTv = TextView(this).apply {
                text = rows.optString(r, "")
                hint = "Time..."
                setHintTextColor(Color.parseColor("#94A3B8"))
                textSize = 10f; gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.parseColor("#334155"))
                setTypeface(null, android.graphics.Typeface.BOLD)
                background = roundedBg("#F8FAFC", "#CBD5E1", 2f, 1)
                setPadding(6, 4, 6, 4)
            }
            rowTv.setOnClickListener {
                openInlineEdit(rowBox, rowTv, rows.optString(r, "")) { newVal ->
                    rows.put(r, newVal)
                    rowTv.text = newVal
                    prefs.edit().putString("planner_rows", rows.toString()).apply()
                }
            }
            rowTv.setOnLongClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete this row?")
                    .setPositiveButton("Delete") { _, _ ->
                        rows.remove(r)
                        prefs.edit().putString("planner_rows", rows.toString()).apply()
                        renderSyllabusView()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                true
            }
            rowBox.addView(rowTv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            leftCol.addView(rowBox, LinearLayout.LayoutParams(timeColW, rowH))
        }

        val hScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            setBackgroundColor(Color.WHITE)
        }
        val rightTable = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dates.forEach { (dKey, dName, dShort) ->
            val isToday = dKey == todayKey
            headerRow.addView(TextView(this).apply {
                text = "$dName\n$dShort"
                textSize = 10.5f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor(if (isToday) "#4338CA" else "#166534"))
                setTypeface(null, android.graphics.Typeface.BOLD)
                background = roundedBg(if (isToday) "#E0E7FF" else "#DCFCE7", if (isToday) "#818CF8" else "#86EFAC", 2f, 2)
            }, LinearLayout.LayoutParams(dayColW, hdrH))
        }
        rightTable.addView(headerRow)

        for (r in 0 until rows.length()) {
            val dataRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            dates.forEach { (dKey, _, _) ->
                val cellKey = "${dKey}__${r}"
                val isPast = try { (dateFmt.parse(dKey)?.before(todayDate)) == true } catch (_: Exception) { false }
                val initialText = gridObj.optString(cellKey, "")
                val cellBox = FrameLayout(this)

                val tv = TextView(this).apply {
                    text = initialText
                    textSize = 10f
                    setTextColor(Color.parseColor("#1E293B"))
                    gravity = Gravity.TOP or Gravity.START
                    background = cellBgFor(cellKey, initialText, isPast)
                    setPadding(6, 6, 6, 6)
                }

                tv.setOnClickListener {
                    openInlineEdit(cellBox, tv, gridObj.optString(cellKey, "")) { newVal ->
                        if (newVal.isEmpty()) gridObj.remove(cellKey) else gridObj.put(cellKey, newVal)
                        tv.text = newVal
                        tv.background = cellBgFor(cellKey, newVal, isPast)
                        prefs.edit().putString("planner_grid", gridObj.toString()).apply()
                    }
                }

                tv.setOnLongClickListener {
                    commitActive()
                    val cur = statusObj.optString(cellKey, "")
                    val next = when (cur) {
                        "" -> "done"
                        "done" -> "missed"
                        else -> ""
                    }
                    if (next.isEmpty()) statusObj.remove(cellKey) else statusObj.put(cellKey, next)
                    prefs.edit().putString("planner_status", statusObj.toString()).apply()
                    tv.background = cellBgFor(cellKey, gridObj.optString(cellKey, ""), isPast)
                    true
                }

                cellBox.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                dataRow.addView(cellBox, LinearLayout.LayoutParams(dayColW, rowH))
            }
            rightTable.addView(dataRow)
        }

        hScroll.addView(rightTable)
        hScroll.post { hScroll.scrollTo(0, 0) }
        splitRow.addView(leftCol)
        splitRow.addView(hScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        vScroll.addView(splitRow)
        root.addView(vScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // ==================== #10 & #11: BACKUP, RESTORE & SETTINGS ====================
    private fun showUtilityMenu() {
        val options = arrayOf(
            "Backup Now (Override Weekly File)",
            "Copy Backup JSON to Clipboard",
            "Import / Restore JSON Backup",
            "Settings (Daily Target & 5AM Reset)"
        )
        AlertDialog.Builder(this)
            .setTitle("Nutan 2 Tools")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val f = WeeklyBackupReceiver.performOverrideBackup(this)
                        Toast.makeText(this, "Saved: ${f.name}", Toast.LENGTH_LONG).show()
                    }
                    1 -> {
                        val f = WeeklyBackupReceiver.performOverrideBackup(this)
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Nutan2Backup", f.readText()))
                        Toast.makeText(this, "Backup JSON copied!", Toast.LENGTH_SHORT).show()
                    }
                    2 -> showImportDialog()
                    3 -> showSettingsDialog()
                }
            }
            .show()
    }

    private fun showImportDialog() {
        val input = EditText(this).apply { hint = "Paste backup JSON here..." }
        AlertDialog.Builder(this)
            .setTitle("Restore JSON Backup")
            .setView(input)
            .setPositiveButton("Restore") { _, _ ->
                try {
                    val obj = JSONObject(input.text.toString().trim())
                    val ed = prefs.edit()
                    if (obj.has("tasks")) ed.putString("tasks", obj.getJSONArray("tasks").toString())
                    if (obj.has("syllabus")) ed.putString("syllabus", obj.getJSONArray("syllabus").toString())
                    if (obj.has("exams")) ed.putString("exams", obj.getJSONArray("exams").toString())
                    if (obj.has("habits")) ed.putString("habits", obj.getJSONArray("habits").toString())
                    if (obj.has("ts_timers")) ed.putString("ts_timers", obj.getJSONArray("ts_timers").toString())
                    if (obj.has("planner_notes")) ed.putString("planner_notes", obj.getJSONArray("planner_notes").toString())
                    if (obj.has("planner_grid")) ed.putString("planner_grid", obj.getJSONObject("planner_grid").toString())
                    if (obj.has("planner_rows")) ed.putString("planner_rows", obj.getJSONArray("planner_rows").toString())
                    if (obj.has("planner_status")) ed.putString("planner_status", obj.getJSONObject("planner_status").toString())
                    ed.apply()
                    renderTab()
                    Toast.makeText(this, "Restore successful!", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    Toast.makeText(this, "Invalid JSON!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSettingsDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 0) }
        val targetIn = EditText(this).apply { setText(prefs.getInt("daily_target_hrs", 8).toString()) }
        val resetIn = EditText(this).apply { setText(prefs.getInt("reset_hour", 5).toString()) }
        box.addView(TextView(this).apply { text = "Daily Target (hours/day):" })
        box.addView(targetIn)
        box.addView(TextView(this).apply { text = "Day Start Reset Hour (e.g. 5 = 5AM):"; setPadding(0, 14, 0, 0) })
        box.addView(resetIn)
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putInt("daily_target_hrs", (targetIn.text.toString().toIntOrNull() ?: 8).coerceIn(1, 18))
                    .putInt("reset_hour", (resetIn.text.toString().toIntOrNull() ?: 5).coerceIn(0, 12))
                    .apply()
                renderTab()
                Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveDailySeconds(dateKey: String, sub: String, secs: Long) {
        prefs.edit().putLong("day_${dateKey}_$sub", secs).apply()
    }



    private fun getScheduledRevisionsForDate(targetKey: String): List<String> {
        val out = mutableListOf<String>()
        val stages = JSONArray(prefs.getString("rev_stages", "[0,1,7,30]"))
        val tasks = runCatching { JSONArray(prefs.getString("tasks", "[]") ?: "[]") }.getOrDefault(JSONArray())
        val c = Calendar.getInstance()
        for (i in 0 until tasks.length()) {
            val o = tasks.getJSONObject(i)
            if (!o.optBoolean("rev", false)) continue
            val baseDate = try { dateFmt.parse(o.optString("date", "")) } catch (_: Exception) { null } ?: continue
            val customStr = o.optString("customRev", "").trim()
            val offsets = if (customStr.isNotEmpty()) {
                customStr.split(",").mapNotNull { it.trim().toIntOrNull() }
            } else {
                (0 until stages.length()).map { stages.getInt(it) }
            }
            offsets.forEachIndexed { sIdx, days ->
                c.time = baseDate
                c.add(Calendar.DAY_OF_YEAR, days)
                if (dateFmt.format(c.time) == targetKey) {
                    out.add("[${o.optString("sub")}] ${o.optString("title")} (Day +$days • #${sIdx + 1})")
                }
            }
        }
        return out
    }

    private fun sumDaysRange(startDaysAgo: Int, endDaysAgo: Int): Long {
        var total = 0L
        val c = Calendar.getInstance()
        for (d in startDaysAgo..endDaysAgo) {
            c.time = Date()
            c.add(Calendar.DAY_OF_YEAR, -d)
            total += getDailyTotalSeconds(dateFmt.format(c.time))
        }
        return total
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
                put("title", "CGL"); put("date", "21/01/2027")
            })
            prefs.edit().putString("exams", arr.toString()).apply()
        }
    }
}
