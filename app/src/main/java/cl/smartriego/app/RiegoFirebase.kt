package cl.smartriego.app

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import org.json.JSONObject
import java.net.URI

internal data class FirebaseConfig(
    val apiKey: String, val appId: String, val project: String,
    val url: String, val googleClientId: String?
) {
    fun connect(context: Context): FirebaseApp {
        val options = FirebaseOptions.Builder().setApiKey(apiKey).setApplicationId(appId)
            .setProjectId(project).setDatabaseUrl(url).build()
        return FirebaseApp.initializeApp(context, options, "SmartRiego")
    }

    companion object {
        fun parse(file: String, extraUrl: String = ""): FirebaseConfig {
            val json = JSONObject(file)
            val project = json.getJSONObject("project_info")
            val clients = json.getJSONArray("client")
            val app = (0 until clients.length()).map(clients::getJSONObject).firstOrNull {
                it.getJSONObject("client_info").getJSONObject("android_client_info")
                    .getString("package_name") == "cl.smartriego.app"
            } ?: error("Registra la app Android con el paquete cl.smartriego.app.")
            val rawUrl = extraUrl.ifBlank { project.optString("firebase_url") }.trim().trimEnd('/')
            val parsed = URI(rawUrl)
            val host = parsed.host.orEmpty()
            require(parsed.scheme == "https" && parsed.userInfo == null && parsed.port == -1 &&
                parsed.path.orEmpty().isEmpty() && parsed.query == null && parsed.fragment == null &&
                (host.endsWith(".firebaseio.com") || host.endsWith(".firebasedatabase.app"))) {
                "Ingresa la URL HTTPS de Realtime Database."
            }
            val oauth = app.optJSONArray("oauth_client")
            val google = (0 until (oauth?.length() ?: 0)).map { oauth!!.getJSONObject(it) }
                .firstOrNull { it.optInt("client_type") == 3 }?.optString("client_id")
            return FirebaseConfig(
                app.getJSONArray("api_key").getJSONObject(0).getString("current_key"),
                app.getJSONObject("client_info").getString("mobilesdk_app_id"),
                project.getString("project_id"), rawUrl, google
            )
        }
    }
}

internal data class Sample(val time: Long, val reading: Reading, val event: Boolean)

internal class RiegoCloud(app: FirebaseApp) {
    val auth = FirebaseAuth.getInstance(app)
    private val db = FirebaseDatabase.getInstance(app)
    private val removers = mutableListOf<() -> Unit>()
    private val ackRemovers = mutableMapOf<String, () -> Unit>()

    private fun root(): DatabaseReference {
        val user = requireNotNull(auth.currentUser)
        check(user.isEmailVerified)
        return db.reference.child("usuarios").child(user.uid)
    }

    private fun values(value: Reading): Map<String, Any> = mapOf(
        "humedad" to value.humidity, "modo" to value.mode, "bombaEncendida" to value.on,
        "umbral" to value.threshold, "fechaHora" to ServerValue.TIMESTAMP
    )

    private fun read(snap: DataSnapshot): Reading? {
        val humidity = snap.child("humedad").getValue(Int::class.java) ?: return null
        val on = snap.child("bombaEncendida").getValue(Boolean::class.java) ?: return null
        val mode = snap.child("modo").getValue(String::class.java) ?: return null
        val threshold = snap.child("umbral").getValue(Int::class.java) ?: return null
        return Reading(humidity, on, mode, threshold)
    }

    fun save(value: Reading, event: Boolean, failure: (String) -> Unit) {
        root().child("historial").push().setValue(values(value) + ("eventoBomba" to event))
            .addOnFailureListener { failure("No se pudo guardar el historial. Revisa las reglas de Firebase.") }
    }

    fun history(from: Long, result: (List<Sample>) -> Unit, failure: (String) -> Unit) {
        root().child("historial").orderByChild("fechaHora").startAt(from.toDouble()).limitToLast(10000)
            .get().addOnSuccessListener { snap ->
                result(snap.children.mapNotNull { entry ->
                    val value = read(entry) ?: return@mapNotNull null
                    val time = entry.child("fechaHora").getValue(Long::class.java) ?: return@mapNotNull null
                    Sample(time, value, entry.child("eventoBomba").getValue(Boolean::class.java) == true)
                })
            }.addOnFailureListener { failure("No se pudo consultar el historial de Firebase.") }
    }

    fun publish(value: Reading, failure: (String) -> Unit) {
        root().child("estado").setValue(values(value))
            .addOnFailureListener { failure("Firebase rechazó la actualización del puente.") }
    }

    fun watchState(result: (Reading?, Long) -> Unit, failure: (String) -> Unit) {
        watch(root().child("estado"), { snap ->
            result(read(snap), snap.child("fechaHora").getValue(Long::class.java) ?: 0)
        }, failure)
    }

    private fun watch(query: Query, result: (DataSnapshot) -> Unit, failure: (String) -> Unit) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) = result(snapshot)
            override fun onCancelled(error: DatabaseError) = failure(error.message)
        }
        query.addValueEventListener(listener)
        removers += { query.removeEventListener(listener) }
    }

    fun order(id: String, action: String, result: (Boolean) -> Unit) {
        val ref = root().child("ordenes").child(id)
        ackRemovers[id] = {}
        ref.setValue(mapOf(
            "accion" to action, "estado" to "pendiente", "fechaHora" to ServerValue.TIMESTAMP,
            "vence" to System.currentTimeMillis() + 12000L
        ))
            .addOnSuccessListener {
                if (!ackRemovers.containsKey(id)) return@addOnSuccessListener
                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val state = snapshot.child("estado").getValue(String::class.java)
                        if (state == "confirmada" || state == "rechazada") {
                            stopOrder(id)
                            result(state == "confirmada")
                            ref.removeValue()
                        }
                    }
                    override fun onCancelled(error: DatabaseError) {
                        stopOrder(id)
                        result(false)
                    }
                }
                ackRemovers[id] = { ref.removeEventListener(listener) }
                ref.addValueEventListener(listener)
            }.addOnFailureListener { if (ackRemovers.remove(id) != null) result(false) }
    }

    fun stopOrder(id: String) { ackRemovers.remove(id)?.invoke() }

    fun watchOrders(active: () -> Boolean, dispatch: (String, String) -> Unit, failure: (String) -> Unit) {
        val query = root().child("ordenes").orderByChild("fechaHora").limitToLast(16)
        watch(query, { snapshots ->
            if (active()) snapshots.children.forEach { entry ->
                val id = entry.key.orEmpty()
                val action = entry.child("accion").getValue(String::class.java).orEmpty()
                val time = entry.child("fechaHora").getValue(Long::class.java) ?: 0
                val age = System.currentTimeMillis() - time
                val expires = entry.child("vence").getValue(Long::class.java) ?: 0
                if (entry.child("estado").getValue(String::class.java) == "pendiente" &&
                    id.matches(Regex("[a-f0-9]{8}")) &&
                    action.matches(Regex("AUTO|MANUAL|ON|OFF|TH=(0|[1-9][0-9]?|100)")) && age in -3000L..10000L && expires > System.currentTimeMillis()) {
                    entry.ref.child("estado").runTransaction(object : Transaction.Handler {
                        override fun doTransaction(current: MutableData): Transaction.Result {
                            if (current.getValue(String::class.java) != "pendiente") return Transaction.abort()
                            current.value = "enviada"
                            return Transaction.success(current)
                        }
                        override fun onComplete(error: DatabaseError?, committed: Boolean, snap: DataSnapshot?) {
                            if (error == null && committed) {
                                if (active() && System.currentTimeMillis() <= expires && System.currentTimeMillis() - time <= 10000L) dispatch(id, action)
                                else acknowledge(id, false)
                            }
                        }
                    }, false)
                }
            }
        }, failure)
    }

    fun acknowledge(id: String, ok: Boolean) {
        root().child("ordenes").child(id).child("estado").setValue(if (ok) "confirmada" else "rechazada")
    }

    fun clearListeners() {
        removers.forEach { it() }
        removers.clear()
        ackRemovers.values.forEach { it() }
        ackRemovers.clear()
    }
}
