@file:Suppress("PackageDirectoryMismatch", "unused")

package android.os

object SystemClock {
    fun elapsedRealtimeNanos(): Long = System.nanoTime()
    fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000
}
