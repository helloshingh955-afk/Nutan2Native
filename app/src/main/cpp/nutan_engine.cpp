#include <jni.h>
#include <string>
#include <sstream>
#include <iomanip>
#include <algorithm>
#include <vector>

extern "C" {

// Format seconds to HH:MM:SS cleanly
JNIEXPORT jstring JNICALL
Java_com_abhishek_nutan2_NativeEngine_formatTime(JNIEnv* env, jobject, jlong totalSeconds) {
    if (totalSeconds < 0) totalSeconds = 0;
    long h = totalSeconds / 3600;
    long m = (totalSeconds % 3600) / 60;
    long s = totalSeconds % 60;
    std::ostringstream oss;
    oss << std::setfill('0') << std::setw(2) << h << ":"
        << std::setfill('0') << std::setw(2) << m << ":"
        << std::setfill('0') << std::setw(2) << s;
    return env->NewStringUTF(oss.str().c_str());
}

// Parse "0659" -> 6h 59m in seconds (blank -> 0 for stopwatch)
JNIEXPORT jlong JNICALL
Java_com_abhishek_nutan2_NativeEngine_parseHHMM(JNIEnv* env, jobject, jstring input) {
    const char* str = env->GetStringUTFChars(input, nullptr);
    std::string s(str);
    env->ReleaseStringUTFChars(input, str);
    if (s.empty() || s.size() > 4) return 0;
    int val = 0;
    try { val = std::stoi(s); } catch (...) { return 0; }
    int hh = val / 100;
    int mm = val % 100;
    return (long)(hh * 3600 + mm * 60);
}

// FIFO sort helper: oldest timestamp stays at index 0, newest goes to bottom
JNIEXPORT jlongArray JNICALL
Java_com_abhishek_nutan2_NativeEngine_sortFifoOrder(JNIEnv* env, jobject, jlongArray timestamps) {
    jsize len = env->GetArrayLength(timestamps);
    std::vector<jlong> vec(len);
    env->GetLongArrayRegion(timestamps, 0, len, vec.data());
    std::sort(vec.begin(), vec.end());
    jlongArray out = env->NewLongArray(len);
    env->SetLongArrayRegion(out, 0, len, vec.data());
    return out;
}

// Heatmap level: 0 = none, 1 = <2h, 2 = 2-5h, 3 = 5-8h, 4 = 8h+ (Yellow)
JNIEXPORT jint JNICALL
Java_com_abhishek_nutan2_NativeEngine_heatmapLevel(JNIEnv*, jobject, jlong seconds) {
    double hours = seconds / 3600.0;
    if (hours <= 0.01) return 0;
    if (hours < 2.0) return 1;
    if (hours < 5.0) return 2;
    if (hours < 8.0) return 3;
    return 4;
}

// Exam projection: monthly average seconds/day * daysLeft -> hours
JNIEXPORT jdouble JNICALL
Java_com_abhishek_nutan2_NativeEngine_projectHours(JNIEnv*, jobject, jlong avgDailySecs, jint daysLeft) {
    if (daysLeft <= 0 || avgDailySecs <= 0) return 0.0;
    return (avgDailySecs * (double)daysLeft) / 3600.0;
}

}
