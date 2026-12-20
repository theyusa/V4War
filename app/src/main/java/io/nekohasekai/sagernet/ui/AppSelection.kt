package io.nekohasekai.sagernet.ui

internal object AppSelection {
    fun installedCount(packages: String, installed: Set<String>): Int =
        packages.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().count { it in installed }
}
