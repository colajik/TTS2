package com.colajik.tts

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium); content()
    }
}

@Composable
private fun Screen(vm: SpeechViewModel = viewModel()) {
    val save = rememberLauncherForActivityResult(CreateDocument("audio/wav")) { it?.let(vm::export) }
    var menu by remember { mutableStateOf(false) }
    var word by remember { mutableStateOf("") }
    var say by remember { mutableStateOf("") }
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Colajik Text to Speech", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(vm.text, vm::edit, Modifier.fillMaxWidth().height(220.dp),
            enabled = !vm.exporting, label = { Text("Script (autosaved)") })
        Text(vm.status)
        if (vm.exporting) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(vm::cancelExport) { Text("Cancel export") }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ if (vm.playing) vm.pause() else vm.play() }) { Text(if (vm.playing) "Pause" else if (vm.position > 0) "Resume" else "Play") }
            OutlinedButton(vm::stop) { Text("Stop") }
            OutlinedButton({ save.launch("colajik.wav") }) { Text("Save WAV") }
        }
        Section("Voice") {
            OutlinedButton({ menu = true }, enabled = !vm.exporting) { Text(vm.voice?.name ?: "No voice") }
            DropdownMenu(menu, { menu = false }) {
                vm.voices.forEach { v ->
                    DropdownMenuItem({ Text("${v.locale.displayName}: ${v.name}") }, { vm.stop(); vm.voice = v; menu = false })
                }
            }
            Text("Speed %.1f× (applies on next Play)".format(vm.speed))
            Slider(vm.speed, { vm.speed = it }, valueRange = 0.5f..2f)
            Text("Pitch %.1f".format(vm.pitch))
            Slider(vm.pitch, { vm.pitch = it }, valueRange = 0.5f..1.5f)
        }
        Section("Pronunciation") {
            OutlinedTextField(word, { word = it }, label = { Text("Word") }, singleLine = true)
            OutlinedTextField(say, { say = it }, label = { Text("Say it as") }, singleLine = true)
            Button({ vm.addWord(word, say); word = ""; say = "" }) { Text("Save word") }
            vm.dict.forEach { (w, s) ->
                Row {
                    TextButton({ word = w; say = s }, Modifier.weight(1f)) { Text("$w → $s") }
                    TextButton({ vm.removeWord(w) }) { Text("Delete") }
                }
            }
        }
    }
}
