package com.abhishek.nutan2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class WeeklyBackupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        performOverrideBackup(context)
    }

    companion object {
        fun performOverrideBackup(context: Context): File {
            val prefs = context.getSharedPreferences("nutan2_store", Context.MODE_PRIVATE)
            val data = JSONObject().apply {
                put("backupTime", SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date()))
                put("tasks", JSONArray(prefs.getString("tasks", "[]")))
                put("syllabus", JSONArray(prefs.getString("syllabus", "[]")))
                put("exams", JSONArray(prefs.getString("exams", "[]")))
                put("habits", JSONArray(prefs.getString("habits", "[]")))
                put("ts_timers", JSONArray(prefs.getString("ts_timers", "[]")))
                put("planner_notes", JSONArray(prefs.getString("planner_notes", "[]")))
                put("planner_grid", JSONObject(prefs.getString("planner_grid", "{}")))
                put("planner_rows", JSONArray(prefs.getString("planner_rows", "[]")))
                put("planner_status", JSONObject(prefs.getString("planner_status", "{}")))
            }
            // Fixed filename so new backup ALWAYS overrides the old one
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val file = File(dir, "nutan2_weekly_backup.json")
            file.writeText(data.toString(2))
            prefs.edit().putLong("last_backup_ts", System.currentTimeMillis()).apply()
            return file
        }
    }
}
