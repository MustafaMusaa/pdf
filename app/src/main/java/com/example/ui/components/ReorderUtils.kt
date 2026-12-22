package com.example.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

fun <T> List<T>.moved(fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex == toIndex || fromIndex !in indices || toIndex !in indices) return this
    val mutable = toMutableList()
    val item = mutable.removeAt(fromIndex)
    mutable.add(toIndex, item)
    return mutable
}

fun findGridTargetIndex(
    dragCenterX: Float,
    dragCenterY: Float,
    boundsMap: Map<Int, Pair<IntOffset, IntSize>>,
    excludeIndex: Int
): Int? {
    var bestIndex: Int? = null
    var bestDist = Float.MAX_VALUE
    for ((index, pair) in boundsMap) {
        val (offset, size) = pair
        val cx = offset.x + size.width / 2f
        val cy = offset.y + size.height / 2f
        val inside = dragCenterX in offset.x.toFloat()..(offset.x + size.width).toFloat() &&
            dragCenterY in offset.y.toFloat()..(offset.y + size.height).toFloat()
        if (inside && index != excludeIndex) {
            return index
        }
        val dx = dragCenterX - cx
        val dy = dragCenterY - cy
        val dist = dx * dx + dy * dy
        if (dist < bestDist) {
            bestDist = dist
            bestIndex = index
        }
    }
    return bestIndex?.takeIf { it != excludeIndex }
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(java.util.Locale.US, "%.2f GB", gb)
}

fun formatShortDate(millis: Long, isRtl: Boolean): String {
    val locale = if (isRtl) java.util.Locale("ar") else java.util.Locale.US
    val sdf = java.text.SimpleDateFormat("d MMM yyyy • HH:mm", locale)
    return sdf.format(java.util.Date(millis))
}
