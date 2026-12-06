package cl.smartriego.app

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import java.util.UUID

internal enum class Screen { WELCOME, LOGIN, CONNECTION, DASHBOARD, HISTORY }

class MainActivity : ComponentActivity() {
    internal var screen by mutableStateOf(Screen.WELCOME)
    internal var configured by mutableStateOf(false)
    internal var googleAvailable by mutableStateOf(false)
    internal var authenticating by mutableStateOf(false)
    internal var status by mutableStateOf("")
    internal var feedback by mutableStateOf("")
    internal var reading by mutableStateOf<Reading?>(null)
    internal var pending by mutableStateOf<String?>(null)
    internal var paired by mutableStateOf<List<BluetoothDevice>>(emptyList())
    internal var remote by mutableStateOf(false)
    internal var bridge by mutableStateOf(false)
    internal var hours by mutableIntStateOf(24)
    internal var history by mutableStateOf<List<Sample>>(emptyList())
    internal var historyLoading by mutableStateOf(false)
    internal var configDialog by mutableStateOf(false)
    internal var configError by mutableStateOf("")
    internal var databaseUrl by mutableStateOf("")

    private var cloud: RiegoCloud? = null
    private var config: FirebaseConfig? = null
    private var link = 0
    private var lastSeen = 0L
    private var sentAt = 0L
    private var lastRecordedAt = 0L
    private var lastRecorded: Reading? = null
    private val bridging = mutableSetOf<String>()
    private val prefs by lazy { getSharedPreferences("firebase-project", Context.MODE_PRIVATE) }
    private val credentials by lazy { CredentialManager.create(this) }
    private val bluetooth by lazy { RiegoBluetooth(::bluetoothStatus, ::receive) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val ack = Regex("""ACK=([a-f0-9]{8});OK=([01])""")
    private val openConfig = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::importConfig)
    }
    private val nearby = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) selectBluetooth() else feedback = "Permite Dispositivos cercanos para conectar."
    }
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (reading != null && now - lastSeen > 8000L) {
                reading = null
                status = "Sin lecturas recientes"
            }
            pending?.let { id ->
                if (now - sentAt > 12000L) {
                    cloud?.stopOrder(id)
                    confirm(id, false)
                }
            }
            main.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(13, 48, 36)
        window.navigationBarColor = android.graphics.Color.rgb(13, 48, 36)
        val saved = prefs.getString("firebaseJson", null)
        val bundled = if (saved == null) runCatching {
            assets.open("google-services.json").bufferedReader().use { it.readText() }
        }.getOrNull() else null
        (saved ?: bundled)?.let { installConfig(it, prefs.getString("databaseUrl", "").orEmpty()) }
        setContent { SmartRiego(this) }
        main.post(tick)
    }

    fun begin() {
        feedback = ""
        screen = if (cloud?.auth?.currentUser?.isEmailVerified == true) Screen.CONNECTION else Screen.LOGIN
    }

    private fun installConfig(raw: String, url: String): Boolean = runCatching {
        val selected = FirebaseConfig.parse(raw, url)
        cloud = RiegoCloud(selected.connect(this))
        config = selected
        configured = true
        googleAvailable = !selected.googleClientId.isNullOrBlank()
        configError = ""
        true
    }.getOrElse {
        configError = "No se pudo configurar Firebase. Revisa el archivo, el paquete y la URL de la base."
        false
    }

    fun chooseConfig() { openConfig.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }

    private fun importConfig(uri: Uri) {
        val raw = runCatching { contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
        if (raw == null || raw.length > 100000) {
            configError = "No se pudo leer google-services.json."
            return
        }
        if (installConfig(raw, databaseUrl)) {
            prefs.edit().putString("firebaseJson", raw).putString("databaseUrl", databaseUrl).apply()
            configDialog = false
            feedback = "Firebase configurado. Ya puedes iniciar sesión."
        }
    }

    fun emailLogin(email: String, password: String, create: Boolean) {
        val auth = cloud?.auth ?: return
        val address = email.trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches() || password.isBlank()) {
            feedback = "Ingresa tu correo y contraseña."
            return
        }
        if (create && password.length < 8) {
            feedback = "Usa al menos 8 caracteres para crear la cuenta."
            return
        }
        authenticating = true
        feedback = ""
        val task = if (create) auth.createUserWithEmailAndPassword(address, password)
            else auth.signInWithEmailAndPassword(address, password)
        task.addOnSuccessListener { result ->
            val user = result.user
            if (user?.isEmailVerified == true) {
                authenticating = false
                begin()
            } else if (user != null) {
                user.sendEmailVerification().addOnCompleteListener { verification ->
                    auth.signOut()
                    authenticating = false
                    feedback = if (verification.isSuccessful)
                        "Te enviamos un enlace. Verifica el correo y vuelve a iniciar sesión."
                    else "El correo aún no está verificado. Revisa tu bandeja o inténtalo más tarde."
                }
            } else {
                authenticating = false
                feedback = "No fue posible iniciar sesión."
            }
        }.addOnFailureListener {
            authenticating = false
            feedback = if (create) "No se pudo crear la cuenta. Revisa el correo y la política de contraseñas."
                else "No se pudo iniciar sesión. Revisa el correo, la contraseña y la conexión."
        }
    }

    fun recover(email: String) {
        val address = email.trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            feedback = "Escribe tu correo para recuperar la contraseña."
            return
        }
        cloud?.auth?.sendPasswordResetEmail(address)?.addOnCompleteListener {
            feedback = "Si la cuenta existe, recibirás un correo para restablecer la contraseña."
        }
    }

    suspend fun googleLogin() {
        val id = config?.googleClientId ?: return
        val auth = cloud?.auth ?: return
        authenticating = true
        feedback = ""
        try {
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(GetSignInWithGoogleOption.Builder(id).build()).build()
            val credential = credentials.getCredential(this, request).credential
            val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
            auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null))
                .addOnCompleteListener { task ->
                    authenticating = false
                    if (task.isSuccessful && auth.currentUser?.isEmailVerified == true) begin()
                    else {
                        auth.signOut()
                        feedback = "No se pudo iniciar sesión con Google. Revisa el proveedor y la huella de la app."
                    }
                }
        } catch (e: CancellationException) {
            authenticating = false
            throw e
        } catch (_: Exception) {
            authenticating = false
            feedback = "No se completó el acceso con Google."
        }
    }

    suspend fun signOut() {
        disconnect()
        cloud?.auth?.signOut()
        screen = Screen.LOGIN
        feedback = ""
        runCatching { credentials.clearCredentialState(ClearCredentialStateRequest()) }
    }

    fun selectBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            nearby.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            feedback = "El teléfono no tiene Bluetooth disponible."
            return
        }
        if (!adapter.isEnabled || adapter.bondedDevices.isEmpty()) {
            feedback = "Activa Bluetooth y vincula el HC-05 en Ajustes."
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            return
        }
        paired = adapter.bondedDevices.sortedBy { it.name.orEmpty() }
    }

    fun connect(device: BluetoothDevice) {
        disconnect()
        screen = Screen.DASHBOARD
        bluetooth.connect(device)
    }

    fun deviceName(device: BluetoothDevice): String =
        runCatching { (device.name ?: "Dispositivo") + " · " + device.address }.getOrDefault("Dispositivo")
    fun dismissDevices() { paired = emptyList() }

    private fun bluetoothStatus(message: String) {
        status = message
        if (!bluetooth.connected) reading = null
    }

    fun viewRemote() {
        disconnect()
        val session = link
        val service = cloud ?: return
        remote = true
        screen = Screen.DASHBOARD
        status = "Buscando teléfono puente…"
        service.watchState({ value, time ->
            if (session == link) {
                val age = System.currentTimeMillis() - time
                reading = value?.takeIf { age in -3000L..8000L }
                lastSeen = SystemClock.elapsedRealtime() - age.coerceIn(0L, 8001L)
                status = if (reading == null) "Teléfono puente sin lecturas recientes" else "Conectado · Firebase"
            }
        }, { if (session == link) feedback = "No se pudo consultar el estado remoto. Revisa las reglas." })
    }

    fun toggleBridge() {
        val service = cloud ?: return
        if (bridge) {
            bridge = false
            service.clearListeners()
            bridging.clear()
            feedback = "Puente desactivado"
        } else if (bluetooth.connected && reading != null) {
            bridge = true
            val session = link
            service.watchOrders({ session == link && bridge && bluetooth.connected && reading != null },
                { id, action ->
                    bridging += id
                    bluetooth.send(id, action) {
                        bridging.remove(id)
                        if (session == link && bridge) service.acknowledge(id, false)
                    }
                }, { if (session == link) feedback = "No se pudo activar el puente. Revisa Firebase." })
            feedback = "Puente activo. Mantén este teléfono conectado."
        } else feedback = "Espera la primera lectura Bluetooth para activar el puente."
    }

    private fun receive(frame: String) {
        val response = ack.matchEntire(frame)
        if (response != null) {
            val id = response.groupValues[1]
            val ok = response.groupValues[2] == "1"
            if (bridge && bridging.remove(id)) cloud?.acknowledge(id, ok)
            confirm(id, ok)
            return
        }
        val value = Reading.parse(frame) ?: return
        reading = value
        status = if (bridge) "Bluetooth conectado · Puente activo" else "Conectado · Bluetooth"
        lastSeen = SystemClock.elapsedRealtime()
        val previous = lastRecorded
        val event = previous != null && previous.on != value.on
        if (previous == null || event || previous.mode != value.mode ||
            previous.threshold != value.threshold || lastSeen - lastRecordedAt >= 60000L) {
            lastRecorded = value
            lastRecordedAt = lastSeen
            cloud?.save(value, event) { feedback = it }
        }
        if (bridge) cloud?.publish(value) { feedback = it }
    }

    fun command(action: String) {
        if (pending != null || reading == null || (!remote && !bluetooth.connected)) return
        val session = link
        val id = UUID.randomUUID().toString().take(8)
        pending = id
        sentAt = SystemClock.elapsedRealtime()
        feedback = ""
        if (remote) cloud?.order(id, action) { if (link == session) confirm(id, it) }
        else bluetooth.send(id, action) { confirm(id, false) }
    }

    private fun confirm(id: String, ok: Boolean) {
        if (pending != id) return
        pending = null
        feedback = if (ok) "Orden confirmada por el Arduino." else "El Arduino no confirmó la orden."
    }

    fun openHistory(period: Int = hours) {
        val service = cloud ?: return
        val session = link
        hours = period
        screen = Screen.HISTORY
        history = emptyList()
        historyLoading = true
        feedback = ""
        service.history(System.currentTimeMillis() - period * 3600000L, { data ->
            if (session == link && hours == period) { history = data; historyLoading = false }
        }, { error ->
            if (session == link && hours == period) { feedback = error; historyLoading = false }
        })
    }

    private fun disconnect() {
        link++
        bluetooth.disconnect()
        cloud?.clearListeners()
        reading = null
        pending = null
        remote = false
        bridge = false
        bridging.clear()
        lastRecorded = null
        history = emptyList()
        historyLoading = false
        feedback = ""
        status = ""
        paired = emptyList()
    }

    fun back() {
        when (screen) {
            Screen.WELCOME -> finish()
            Screen.LOGIN -> { feedback = ""; screen = Screen.WELCOME }
            Screen.CONNECTION -> { feedback = ""; screen = Screen.WELCOME }
            Screen.DASHBOARD -> { disconnect(); screen = Screen.CONNECTION }
            Screen.HISTORY -> { feedback = ""; screen = Screen.DASHBOARD }
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        disconnect()
        bluetooth.close()
        super.onDestroy()
    }
}
