package com.v2ray.ang.root

import android.content.Context
import android.content.pm.PackageManager
import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Read-only local inspection. No APK code is executed and no packages are uploaded.
 * Only unambiguous literal class namespace signatures are matched; obfuscated code,
 * unsupported regex signatures, native libraries and dynamically loaded code are not covered.
 */
internal object RootAppAudit {
    data class Permission(val name: String, val granted: Boolean)
    data class Result(
        val permissions: List<Permission>,
        val trackers: List<String>,
        val inspectedClasses: Int,
        val partial: Boolean,
    )

    internal fun literalNamespace(raw: String): String? {
        val value = raw.trim().removePrefix("^").replace("\\.", ".").trimEnd('.')
        return value.takeIf { it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")) }
    }

    @Suppress("DEPRECATION")
    suspend fun inspect(context: Context, pkg: String): Result {
        val pm = context.packageManager
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        val permissions = info.requestedPermissions.orEmpty().mapIndexed { index, name ->
            Permission(name, (info.requestedPermissionsFlags?.getOrNull(index) ?: 0) and
                PackageManager.REQUESTED_PERMISSION_GRANTED != 0)
        }.sortedBy { it.name }
        val app = requireNotNull(info.applicationInfo)
        val db = context.assets.open("privacy/exodus-trackers.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("trackers")
        }
        val namespaces = mutableMapOf<String, MutableSet<String>>()
        for (id in db.keys()) {
            val item = db.getJSONObject(id)
            val name = item.optString("name").takeIf { it.isNotBlank() } ?: continue
            item.optString("code_signature").split('|').mapNotNull(::literalNamespace).forEach {
                namespaces.getOrPut(it) { mutableSetOf() }.add(name)
            }
        }
        val paths = (listOf(app.sourceDir) + app.splitSourceDirs.orEmpty()).distinct()
        val matches = sortedSetOf<String>()
        var inspected = 0
        var partial = false
        var bytes = 0L
        scan@ for (path in paths.take(64)) {
            coroutineContext.ensureActive()
            val apk = File(path)
            bytes += apk.length()
            if (!apk.canRead() || bytes > 512L * 1024 * 1024) {
                partial = true
                break
            }
            try {
                val container = DexFileFactory.loadDexContainer(apk, Opcodes.getDefault())
                for (entry in container.dexEntryNames) {
                    coroutineContext.ensureActive()
                    val dex = container.getEntry(entry)?.dexFile ?: continue
                    for (definition in dex.classes) {
                        coroutineContext.ensureActive()
                        if (++inspected > 300000) { partial = true; break@scan }
                        var namespace = definition.type.removePrefix("L").removeSuffix(";").replace('/', '.')
                        while (namespace.contains('.')) {
                            namespaces[namespace]?.let(matches::addAll)
                            namespace = namespace.substringBeforeLast('.')
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                partial = true
            }
        }
        if (paths.size > 64 || inspected == 0) partial = true
        return Result(permissions, matches.toList(), inspected.coerceAtMost(300000), partial)
    }
}
