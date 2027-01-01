// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Actualizaciones desde las versiones publicadas en GitHub.
 *
 * Solo se usa desde los ajustes (nunca desde el teclado mientras se escribe) y solo se conecta a
 * GitHub: pide la última versión publicada y, si el usuario quiere, descarga su APK. Antes de
 * instalarla comprueba que es LinceBoard, que es más nueva y que está firmada con la misma clave.
 */
object Actualizador {
    private const val TAG = "Actualizador"
    private const val REPO = "comcinco/linceboard"
    private const val URL_ULTIMA = "https://api.github.com/repos/$REPO/releases/latest"
    const val URL_VERSIONES = "https://github.com/$REPO/releases"
    const val PREF_AUTOMATICO = "actualizar_automatico"
    private const val PREF_ULTIMA_BUSQUEDA = "actualizar_ultima_busqueda"
    private const val UN_DIA = 24 * 60 * 60 * 1000L
    private const val ACCION_RESULTADO = "es.linceboard.RESULTADO_INSTALACION"

    class Version(val nombre: String, val url: String, val notas: String, val bytes: Long)

    sealed class Estado {
        data object Nada : Estado()
        data object Buscando : Estado()
        data object AlDia : Estado()
        data class Disponible(val version: Version) : Estado()
        data class Descargando(val version: Version, val progreso: Float) : Estado()
        data class Instalando(val version: Version) : Estado()
        data class Permiso(val version: Version) : Estado()
        data class Error(val mensaje: String, val version: Version? = null) : Estado()
    }

    val estado = MutableStateFlow<Estado>(Estado.Nada)

    /** Al abrir los ajustes: busca, como mucho, una vez al día (si el usuario no lo ha desactivado). */
    fun buscarSiToca(context: Context) {
        val prefs = context.prefs()
        if (!prefs.getBoolean(PREF_AUTOMATICO, true)) return
        if (System.currentTimeMillis() - prefs.getLong(PREF_ULTIMA_BUSQUEDA, 0) < UN_DIA) return
        buscar(context, silencioso = true)
    }

    /** Busca la última versión. En modo silencioso, un error no se muestra. */
    fun buscar(context: Context, silencioso: Boolean = false) {
        val e = estado.value
        if (e is Estado.Buscando || e is Estado.Descargando || e is Estado.Instalando) return
        estado.value = Estado.Buscando
        val app = context.applicationContext
        Thread {
            estado.value = try {
                val v = ultimaVersion()
                app.prefs().edit { putLong(PREF_ULTIMA_BUSQUEDA, System.currentTimeMillis()) }
                if (v != null && esMasNueva(v.nombre, BuildConfig.VERSION_NAME)) Estado.Disponible(v) else Estado.AlDia
            } catch (ex: Exception) {
                Log.w(TAG, "no se puede buscar la actualización", ex)
                if (silencioso) Estado.Nada else Estado.Error("No se puede conectar con GitHub.")
            }
        }.start()
    }

    private fun ultimaVersion(): Version? {
        val c = URL(URL_ULTIMA).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "LinceBoard")
            if (c.responseCode == 404) return null // aún no hay versiones publicadas
            if (c.responseCode != 200) throw IllegalStateException("GitHub respondió ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val nombre = j.getString("tag_name").removePrefix("v")
            val assets = j.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk"))
                    return Version(nombre, a.getString("browser_download_url"), j.optString("body"), a.optLong("size"))
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    /** Compara «0.9.10» con «0.9.8» número a número. */
    fun esMasNueva(nueva: String, actual: String): Boolean {
        fun partes(v: String) = v.split('.', '-').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = partes(nueva)
        val b = partes(actual)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Descarga la APK, la comprueba y pide a Android que la instale. */
    fun actualizar(context: Context, v: Version) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            // Android pide permitir la instalación desde LinceBoard una vez.
            estado.value = Estado.Permiso(v)
            context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        estado.value = Estado.Descargando(v, 0f)
        Thread {
            try {
                val apk = descargar(app, v)
                comprobar(app, apk)
                estado.value = Estado.Instalando(v)
                instalar(app, apk)
            } catch (ex: Exception) {
                Log.w(TAG, "no se puede actualizar", ex)
                estado.value = Estado.Error(ex.message ?: "No se puede descargar la actualización.", v)
            }
        }.start()
    }

    private fun descargar(context: Context, v: Version): File {
        val dir = File(context.cacheDir, "actualizacion").apply { deleteRecursively(); mkdirs() }
        val destino = File(dir, "LinceBoard.apk")
        var url = URL(v.url)
        // GitHub redirige a otro servidor para la descarga.
        repeat(5) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "LinceBoard")
            try {
                when (c.responseCode) {
                    in 300..399 -> { url = URL(url, c.getHeaderField("Location")); return@repeat }
                    200 -> {
                        val total = c.contentLengthLong.takeIf { it > 0 } ?: v.bytes
                        var leidos = 0L
                        c.inputStream.use { ent ->
                            destino.outputStream().use { sal ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = ent.read(buf)
                                    if (n < 0) break
                                    sal.write(buf, 0, n)
                                    leidos += n
                                    if (total > 0) estado.value = Estado.Descargando(v, (leidos.toFloat() / total).coerceAtMost(1f))
                                }
                            }
                        }
                        return destino
                    }
                    else -> throw IllegalStateException("La descarga falló (código ${c.responseCode}).")
                }
            } finally {
                c.disconnect()
            }
        }
        throw IllegalStateException("La descarga falló (demasiadas redirecciones).")
    }

    /** La APK debe ser LinceBoard, más nueva que la instalada y firmada con la misma clave. */
    private fun comprobar(context: Context, apk: File) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val nueva = pm.getPackageArchiveInfo(apk.path, flags)
            ?: throw IllegalStateException("El archivo descargado no es una APK válida.")
        val actual = pm.getPackageInfo(context.packageName, flags)
        if (nueva.packageName != context.packageName)
            throw IllegalStateException("La APK descargada no es LinceBoard.")
        if (codigo(nueva) <= codigo(actual))
            throw IllegalStateException("La APK descargada no es más nueva que la instalada.")
        if (huellas(nueva) != huellas(actual) || huellas(actual).isEmpty())
            throw IllegalStateException("La firma de la APK descargada no es la de LinceBoard. No se instala.")
    }

    @Suppress("DEPRECATION")
    private fun codigo(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun huellas(p: PackageInfo): Set<String> {
        val firmas = if (Build.VERSION.SDK_INT >= 28) {
            val s = p.signingInfo ?: return emptySet()
            if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
        } else p.signatures
        return firmas.orEmpty().mapTo(HashSet()) { f ->
            MessageDigest.getInstance("SHA-256").digest(f.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    private fun instalar(context: Context, apk: File) {
        val instalador = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = instalador.createSession(params)
        instalador.openSession(id).use { sesion ->
            apk.inputStream().use { ent ->
                sesion.openWrite("LinceBoard.apk", 0, apk.length()).use { sal ->
                    ent.copyTo(sal)
                    sesion.fsync(sal)
                }
            }
            val intent = Intent(context, ReceptorInstalacion::class.java).setAction(ACCION_RESULTADO)
            val banderas = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            sesion.commit(PendingIntent.getBroadcast(context, id, intent, banderas).intentSender)
        }
    }

    /** Respuesta de Android a la instalación. */
    class ReceptorInstalacion : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val actual = estado.value
            val v = (actual as? Estado.Instalando)?.version
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirmar = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    context.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> estado.value = Estado.AlDia // normalmente la app se reinicia antes
                else -> {
                    val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    Log.w(TAG, "instalación fallida: $msg")
                    estado.value = Estado.Error("Android no ha instalado la actualización.", v)
                }
            }
        }
    }
}
