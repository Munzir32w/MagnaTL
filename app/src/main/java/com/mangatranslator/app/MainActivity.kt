package com.mangatranslator.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App() }
    }
}

private val tabs = listOf(
    Triple("Home", Icons.Default.Home, "Belum ada komik."),
    Triple("Library", Icons.Default.Menu, "Library kosong."),
    Triple("Translation", Icons.Default.Refresh, "Tidak ada tugas terjemahan."),
    Triple("Settings", Icons.Default.Settings, ""),
)

@Composable
private fun App() {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    val coreOk = remember {
        runCatching { NativeCore.buildMask(1, 1, intArrayOf(0, 0, 1, 1), 0)?.get(0) == (-1).toByte() }
            .getOrDefault(false)
    }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val vm: LibraryViewModel = viewModel()
    var comicId by rememberSaveable { mutableStateOf<Long?>(null) }
    var reading by rememberSaveable { mutableStateOf<Long?>(null) }
    MaterialTheme(colorScheme = colors) {
        val read = reading
        if (read != null) ReaderScreen(vm, read) { reading = null } else Scaffold(bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, (title, icon, _) ->
                    NavigationBarItem(selected == i, { selected = i; comicId = null }, { Icon(icon, null) }, label = { Text(title) })
                }
            }
        }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                val open = comicId
                when {
                    open != null -> DetailScreen(vm, open, { reading = open }) { comicId = null }
                    selected < 2 -> ComicsScreen(vm, selected == 1) { comicId = it }
                    selected == 3 -> SettingsScreen(vm.settings, coreOk)
                    else -> Column(Modifier.fillMaxSize().padding(24.dp),
                        Arrangement.Center, Alignment.CenterHorizontally) {
                        Text(tabs[selected].first, style = MaterialTheme.typography.headlineMedium)
                        Text(if (vm.busy) vm.message else tabs[selected].third)
                    }
                }
            }
        }
    }
}
