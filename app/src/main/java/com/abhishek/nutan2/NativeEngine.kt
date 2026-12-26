package com.abhishek.nutan2

object NativeEngine {
    init { System.loadLibrary("nutan_engine") }
    external fun formatTime(totalSeconds: Long): String
    external fun parseHHMM(input: String): Long
    external fun sortFifoOrder(timestamps: LongArray): LongArray
    external fun heatmapLevel(seconds: Long): Int
    external fun projectHours(avgDailySecs: Long, daysLeft: Int): Double
}
