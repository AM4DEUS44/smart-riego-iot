package cl.smartriego.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val Ink = Color(0xFF0D3024)
private val Green = Color(0xFF157353)
private val Mint = Color(0xFFDAF1DB)
private val Paper = Color(0xFFF3F7F1)
private val Muted = Color(0xFF4C6558)
private val Gold = Color(0xFF9E5C11)
private val palette = lightColorScheme(primary = Green, onPrimary = Color.White,
    secondaryContainer = Mint, onSecondaryContainer = Ink, background = Paper,
    surface = Color.White, onSurface = Ink, onBackground = Ink)

@Composable
internal fun SmartRiego(app: MainActivity) {
    val scope = rememberCoroutineScope()
    MaterialTheme(colorScheme = palette) {
        BackHandler(enabled = app.screen != Screen.WELCOME && !app.authenticating) { app.back() }
        key(app.screen) {
            Column(Modifier.fillMaxSize()
                .background(if (app.screen == Screen.WELCOME) Ink else Paper)
                .verticalScroll(rememberScrollState()).imePadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp)) {
                when (app.screen) {
                    Screen.WELCOME -> Welcome(app::begin)
                    Screen.LOGIN -> Login(app, google = { scope.launch { app.googleLogin() } })
                    Screen.CONNECTION -> Connections(app)
                    Screen.DASHBOARD -> Dashboard(app, logout = { scope.launch { app.signOut() } })
                    Screen.HISTORY -> History(app)
                }
            }
        }
        if (app.configDialog) FirebaseSetup(app)
        if (app.paired.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = app::dismissDevices,
                title = { Text("Selecciona tu HC-05") },
                text = {
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        for (device in app.paired) {
                            TextButton(onClick = { app.connect(device) }) { Text(app.deviceName(device)) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = app::dismissDevices) { Text("Cancelar") } }
            )
        }
    }
}

@Composable
private fun Welcome(begin: () -> Unit) {
    Text("SMART RIEGO / IoT", color = Mint, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold)
    Image(painterResource(R.drawable.riego_logo), contentDescription = null,
        modifier = Modifier.fillMaxWidth().height(238.dp), contentScale = ContentScale.Fit)
    Text("Smart Riego IoT", style = MaterialTheme.typography.displaySmall, color = Color.White,
        fontWeight = FontWeight.Bold)
    Text("Cuida tu huerto desde el teléfono", color = Mint, style = MaterialTheme.typography.headlineSmall)
    Text("Conecta, supervisa y riega.", color = Mint)
    Action("Comenzar", begin, solid = false)
}

@Composable
private fun Login(app: MainActivity, google: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    TextButton(onClick = app::back, enabled = !app.authenticating) { Text("‹  Volver") }
    Heading(if (create) "Crea tu cuenta" else "Inicia sesión",
        if (create) "Usa tu correo para proteger los datos de tu huerto."
        else "Accede para gestionar tu sistema de riego.")
    if (!app.configured) {
        Panel(Mint) {
            Text("Configura Firebase", fontWeight = FontWeight.Bold)
            Text("Importa google-services.json de tu proyecto para habilitar el acceso.", color = Muted)
            Action("Configurar Firebase", { app.configDialog = true })
        }
    }
    val enabled = app.configured && !app.authenticating
    OutlinedTextField(email, { email = it }, label = { Text("Correo electrónico") },
        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    OutlinedTextField(password, { password = it }, label = { Text("Contraseña") },
        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    Action(if (app.authenticating) "Verificando…" else if (create) "Crear cuenta" else "Iniciar sesión",
        { app.emailLogin(email, password, create); password = "" }, enabled = enabled)
    TextButton(onClick = { create = !create; password = ""; app.feedback = "" }, enabled = enabled) {
        Text(if (create) "Ya tengo una cuenta" else "Crear una cuenta")
    }
    if (!create) {
        TextButton(onClick = { app.recover(email) }, enabled = enabled) { Text("Olvidé mi contraseña") }
        if (app.googleAvailable) Action("Continuar con Google", google, solid = false, enabled = enabled)
    }
    Feedback(app.feedback)
}

@Composable
private fun FirebaseSetup(app: MainActivity) {
    AlertDialog(onDismissRequest = { app.configDialog = false }, title = { Text("Configurar Firebase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Importa el archivo Android de tu proyecto Firebase. Añade la URL de Realtime Database si no está en el archivo.")
                OutlinedTextField(app.databaseUrl, { app.databaseUrl = it }, singleLine = true,
                    label = { Text("URL HTTPS de la base") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Feedback(app.configError)
            }
        },
        confirmButton = { TextButton(onClick = app::chooseConfig) { Text("Elegir archivo") } },
        dismissButton = { TextButton(onClick = { app.configDialog = false }) { Text("Cancelar") } })
}

@Composable
private fun Connections(app: MainActivity) {
    TextButton(onClick = app::back) { Text("‹  Volver") }
    Heading("Conecta tu sistema", "Elige cómo cuidar tu huerto.")
    Panel {
        Text("Bluetooth", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("HC-05 · Arduino UNO", color = Muted)
        Action("Conectar", app::selectBluetooth)
    }
    Panel {
        Text("Por internet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Consulta y controla el riego desde otro teléfono.", color = Muted)
        Action("Abrir control remoto", app::viewRemote, solid = false)
    }
    Panel(Mint) {
        Text("Un teléfono hace de puente", fontWeight = FontWeight.Bold)
        Text("En el primero, conecta el HC-05 y activa el puente. En el segundo, inicia sesión con la misma cuenta.", color = Muted)
    }
    Feedback(app.feedback)
}

@Composable
private fun Dashboard(app: MainActivity, logout: () -> Unit) {
    var edit by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf("") }
    val reading = app.reading
    val enabled = reading != null && app.pending == null
    val automatic = reading?.mode == "AUTO"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text("Mi riego", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        TextButton(onClick = logout) { Text("Cerrar sesión") }
    }
    Text(app.status, color = Green, fontWeight = FontWeight.SemiBold)
    Panel {
        Text("Humedad del suelo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(reading?.let { "${it.humidity} %" } ?: "— %",
            style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
        Text(when {
            reading == null -> "Esperando lectura"
            reading.humidity <= reading.threshold -> "Tierra seca"
            else -> "Humedad sobre el umbral"
        }, color = if (reading != null && reading.humidity <= reading.threshold) Gold else Muted)
        LinearProgressIndicator(progress = { (reading?.humidity ?: 0) / 100f },
            modifier = Modifier.fillMaxWidth().height(9.dp), color = Green, trackColor = Mint,
            strokeCap = StrokeCap.Round)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0 % · Seco", color = Muted)
            Text("100 % · Húmedo", color = Muted)
        }
        Text("Estimación relativa del sensor", color = Muted, fontSize = 13.sp)
    }
    Panel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("Automático", { app.command("AUTO") }, Modifier.weight(1f),
                solid = automatic, enabled = enabled && !automatic)
            Action("Manual", { app.command("MANUAL") }, Modifier.weight(1f),
                solid = reading?.mode == "MANUAL", enabled = enabled && automatic)
        }
        Text("Umbral de humedad · " + (reading?.let { "${it.threshold} %" } ?: "—"), color = Muted)
        Action("Ajustar umbral", { value = reading?.threshold?.toString().orEmpty(); edit = true },
            solid = false, enabled = enabled)
        Text(when (reading?.on) {
            true -> "Bomba encendida"
            false -> "Bomba apagada"
            null -> "Bomba sin datos"
        }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Action(if (reading?.on == true) "Apagar bomba" else "Encender bomba",
            { app.command(if (reading?.on == true) "OFF" else "ON") },
            enabled = enabled && (!automatic || reading?.on == true))
        Feedback(if (app.pending != null) "Esperando confirmación del Arduino…" else app.feedback)
    }
    Action("Ver historial", { app.openHistory() }, solid = false)
    if (!app.remote) {
        Action(if (app.bridge) "Desactivar puente por internet" else "Activar puente por internet",
            app::toggleBridge, solid = false)
    }
    TextButton(onClick = app::back) { Text("Desconectar") }
    if (edit) {
        val threshold = value.toIntOrNull()?.takeIf { it in 0..100 }
        AlertDialog(onDismissRequest = { edit = false }, title = { Text("Umbral de humedad (%)") },
            text = { OutlinedTextField(value, { value = it }, singleLine = true,
                label = { Text("Entre 0 y 100") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = {
                TextButton(onClick = { app.command("TH=$threshold"); edit = false },
                    enabled = threshold != null && enabled) { Text("Enviar") }
            },
            dismissButton = { TextButton(onClick = { edit = false }) { Text("Cancelar") } })
    }
}

@Composable
private fun History(app: MainActivity) {
    TextButton(onClick = app::back) { Text("‹  Mi riego") }
    Heading("Historial", "Así evoluciona tu huerto.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Últimas 24 h", { app.openHistory(24) }, Modifier.weight(1f), solid = app.hours == 24)
        Action("Últimos 7 días", { app.openHistory(168) }, Modifier.weight(1f), solid = app.hours == 168)
    }
    val readings = app.history
    Panel {
        Text("Humedad del suelo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        when {
            app.historyLoading -> CircularProgressIndicator()
            readings.isEmpty() -> Text(if (app.feedback.isBlank()) "Todavía no hay registros en este período." else app.feedback, color = Muted)
            else -> {
                val latest = readings.last()
                Text("Última lectura · ${latest.reading.humidity} %", color = Green, fontWeight = FontWeight.Bold)
                Text("Umbral automático · ${latest.reading.threshold} %", color = Muted)
                Timeline(readings, latest.reading.threshold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(readings.first().time)), color = Muted, fontSize = 12.sp)
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(latest.time)), color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
    Text("Actividad reciente", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    val events = readings.asReversed().filter { it.event }.take(12)
    if (events.isEmpty() && !app.historyLoading) Text("Aún no hay cambios de estado de la bomba.", color = Muted)
    for (event in events) {
        Panel {
            Text(if (event.reading.on) "Bomba encendida" else "Bomba apagada", fontWeight = FontWeight.Bold)
            val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(event.time))
            val mode = if (event.reading.mode == "AUTO") "Automático" else "Manual"
            Text("$date · $mode · ${event.reading.humidity} %", color = Muted)
        }
    }
}

@Composable
private fun Timeline(readings: List<Sample>, threshold: Int) {
    Canvas(Modifier.fillMaxWidth().height(160.dp)) {
        fun y(value: Int) = size.height - value * size.height / 100
        fun point(sample: Sample): Offset {
            val first = readings.first().time
            val duration = (readings.last().time - first).coerceAtLeast(1)
            val fraction = (sample.time - first).toDouble() / duration
            return Offset((fraction * size.width).toFloat(), y(sample.reading.humidity))
        }
        for (mark in listOf(0, 25, 50, 75, 100)) {
            drawLine(Mint, Offset(0f, y(mark)), Offset(size.width, y(mark)), 1.dp.toPx())
        }
        drawLine(Gold, Offset(0f, y(threshold)), Offset(size.width, y(threshold)), 1.dp.toPx())
        readings.zipWithNext().forEach { (a, b) ->
            drawLine(Green, point(a), point(b), 3.dp.toPx(), cap = StrokeCap.Round)
        }
        drawCircle(Green, 4.dp.toPx(), point(readings.last()))
    }
}

@Composable
private fun Heading(title: String, text: String) {
    Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Muted)
}

@Composable
private fun Panel(color: Color = Color.White, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = color, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun Action(label: String, action: () -> Unit, modifier: Modifier = Modifier,
    solid: Boolean = true, enabled: Boolean = true) {
    Button(onClick = action, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (solid) Green else Mint, contentColor = if (solid) Color.White else Ink,
            disabledContainerColor = if (solid) Green.copy(alpha = 0.66f) else Mint,
            disabledContentColor = if (solid) Color.White else Muted)) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Feedback(message: String) {
    if (message.isNotBlank()) Text(message, color = Muted, style = MaterialTheme.typography.bodyMedium)
}
