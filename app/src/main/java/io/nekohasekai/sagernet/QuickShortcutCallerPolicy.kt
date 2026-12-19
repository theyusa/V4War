package io.nekohasekai.sagernet

/** Pure caller policy shared by shortcut activities and JVM unit tests. */
internal object QuickShortcutCallerPolicy {
    fun isAllowed(callerPackage: String?, selfPackage: String): Boolean =
        callerPackage == null || callerPackage == selfPackage
}
