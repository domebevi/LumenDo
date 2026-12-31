package dev.odinportal.lumen.privileged

/**
 * LumenDo: takes Lumen's own accessibility service out of Android's enabled list and puts it back, as root. Android doesn't
 * bind a service again after its app crashed, though it stays listed: only off and on again starts it afresh, as by hand
 * in Android's settings (user, 2026-12-31: no menu in any game). The other apps' entries are read and written back by the
 * shell itself, in their order: no command carries their names.
 */
internal object OwnAccessibilityRebind {
    /** Android must have seen it off before it is on again. */
    const val OFF_MILLIS = 1_000L

    fun offCommand(ownPackage: String): String {
        requireNotNull(OwnAccessibilityPolicy.component(ownPackage)) { "invalid package name" }
        return "$READ&&case \$v in *$ownPackage/*)settings put \$k \"\$(echo \$v|tr : '\\n'|grep -v ^$ownPackage/|paste -sd: -)\";;esac&&echo ok"
    }

    fun onCommand(ownPackage: String): String {
        val component = requireNotNull(OwnAccessibilityPolicy.component(ownPackage)) { "invalid package name" }
        return "c=$component;$READ&&case \$v in null|'')v=\$c;;*\$c*);;*)v=\$v:\$c;;esac&&settings put \$k \$v&&echo ok"
    }

    /** Accessibility as a whole: Android switches it off with its last service. */
    const val SWITCH_COMMAND = "settings put secure accessibility_enabled 1&&echo ok"

    fun done(reply: String?): Boolean = reply?.trim() == "ok"

    private const val READ = "k='secure enabled_accessibility_services';v=\$(settings get \$k)"
}
