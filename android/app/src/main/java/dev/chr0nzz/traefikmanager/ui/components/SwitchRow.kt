package dev.chr0nzz.traefikmanager.ui.components

import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

fun Modifier.switchRow(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit): Modifier =
    toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)

@Composable
fun RowSwitch(checked: Boolean, enabled: Boolean = true) {
    Switch(checked = checked, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize(), enabled = enabled)
}
