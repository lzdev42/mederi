package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import xyz.mederi.ui.components.hasSpecificRole
import xyz.mederi.ui.components.roleLabelOf

@Composable
internal fun arSubagentRoleLabel(role: String): String {
    val value = role.trim()
    if (!hasSpecificRole(value)) return roleLabelOf("")
    return when (value.uppercase()) {
        "EXECUTOR", "RESEARCHER", "BROWSER_OPERATOR", "BROWSER_BRAIN" -> roleLabelOf(value)
        else -> value
    }
}
