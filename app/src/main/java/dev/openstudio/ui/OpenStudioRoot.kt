package dev.openstudio.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily

@Composable
fun OpenStudioRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Text(
            "OPENSTUDIO",
            color = Brass,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(Modifier.weight(1f)) {
            when (tab) {
                0 -> FlowCanvasScreen()
                1 -> CallLedgerScreen()
                else -> SettingsAndRulesScreen()
            }
        }
        NavigationBar(containerColor = SurfaceInk) {
            listOf("Flow", "Ledger", "Rules").forEachIndexed { index, label ->
                NavigationBarItem(
                    selected = tab == index,
                    onClick = { tab = index },
                    label = { Text(label) },
                    icon = {},
                    colors = NavigationBarItemDefaults.colors(
                        selectedTextColor = Brass,
                        unselectedTextColor = Muted,
                        indicatorColor = Ink,
                    ),
                )
            }
        }
    }
}
