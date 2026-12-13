package com.yzquierdo.relay

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yzquierdo.relay.ui.ChannelsScreen
import com.yzquierdo.relay.ui.RadioScreen
import com.yzquierdo.relay.ui.RelayViewModel
import com.yzquierdo.relay.ui.RepeatersScreen
import com.yzquierdo.relay.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val vm: RelayViewModel by viewModels()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                dark -> darkColorScheme(primary = Color(0xFFFFB300))
                else -> lightColorScheme(primary = Color(0xFFB26A00))
            }
            MaterialTheme(colorScheme = scheme) {
                val s by vm.state.collectAsStateWithLifecycle()
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val tabs = listOf<Pair<String, ImageVector>>(
                    "Radio" to Icons.Filled.Radio,
                    "Channels" to Icons.Filled.FormatListNumbered,
                    "Repeaters" to Icons.Filled.SettingsInputAntenna,
                    "Settings" to Icons.Filled.Tune,
                )
                Scaffold(
                    topBar = {
                        TopAppBar(title = {
                            Text(if (s.dirty) "Relay • UV-5R  (unsaved)" else "Relay • UV-5R")
                        })
                    },
                    bottomBar = {
                        NavigationBar {
                            tabs.forEachIndexed { i, (label, icon) ->
                                NavigationBarItem(
                                    selected = tab == i, onClick = { tab = i },
                                    icon = { Icon(icon, contentDescription = label) }, label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { pad ->
                    Box(Modifier.padding(pad)) {
                        when (tab) {
                            0 -> RadioScreen(vm, s)
                            1 -> ChannelsScreen(vm, s)
                            2 -> RepeatersScreen(vm, s)
                            else -> SettingsScreen(vm, s)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshUsb()
    }
}
