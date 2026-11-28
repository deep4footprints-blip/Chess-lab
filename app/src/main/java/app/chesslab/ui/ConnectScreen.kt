package app.chesslab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.engine.EngineStatus

@Composable
fun ConnectScreen(vm: MainViewModel) {
    var token by rememberSaveable { mutableStateOf("") }
    val busy by vm.connectBusy.collectAsStateWithLifecycle()
    val error by vm.connectError.collectAsStateWithLifecycle()
    val engine by vm.engineStatus.collectAsStateWithLifecycle()
    val test by vm.selfTest.collectAsStateWithLifecycle()
    val testBusy by vm.selfTestBusy.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Chess Lab", style = MaterialTheme.typography.headlineMedium)
        Muted("Import your Lichess games, analyse them with Stockfish running on this phone, and see where your decisions cost you.")

        Section("1 · Connect Lichess (read-only)") {
            Muted(
                "Create a personal access token at lichess.org → Preferences → API access tokens. " +
                    "Give it no scopes (or only 'Read preferences/games' if you want private games). " +
                    "The token is stored encrypted on this device, sent only to lichess.org, and never logged or exported.",
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it.trim() },
                label = { Text("Personal access token") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { vm.connect(token) }, enabled = token.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
                Text(if (busy) "Verifying…" else "Verify and connect")
            }
            Muted("To revoke access later, delete the token on lichess.org (API access tokens page).")
        }

        Section("2 · Engine check") {
            when (val e = engine) {
                is EngineStatus.Ready -> Muted("${e.info.name} ready (${e.info.elfMachine}, WDL ${if (e.info.supportsWdl) "on" else "off"}).")
                is EngineStatus.Failed -> Text(e.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else -> Muted("Checking engine…")
            }
            OutlinedButton(onClick = { vm.runSelfTest() }, enabled = !testBusy, modifier = Modifier.fillMaxWidth()) { Text("Run engine self-test") }
            test?.forEach { Muted(it) }
        }
    }
}
