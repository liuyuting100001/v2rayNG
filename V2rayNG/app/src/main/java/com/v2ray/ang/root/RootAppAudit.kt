package com.v2ray.ang.root

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.content.pm.ApplicationInfo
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
    data class Permission(val name: String, val granted: Boolean, val label: String, val editable: Boolean)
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
    fun readPermissions(context: Context, pkg: String): List<Permission> {
        val pm = context.packageManager
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        val app = requireNotNull(info.applicationInfo)
        val editableApp = app.uid != context.applicationInfo.uid &&
            app.uid % 100000 >= 10000 && app.targetSdkVersion >= 23 &&
            app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or ApplicationInfo.FLAG_PERSISTENT) == 0 &&
            pm.getPackagesForUid(app.uid).orEmpty().let { it.size == 1 && it[0] == pkg }
        return info.requestedPermissions.orEmpty().map { name ->
            val definition = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val dangerous = definition != null &&
                (definition.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS
            Permission(name, pm.checkPermission(name, pkg) == PackageManager.PERMISSION_GRANTED,
                definition?.loadLabel(pm)?.toString() ?: name, editableApp && dangerous)
        }.sortedWith(compareByDescending<Permission> { it.editable }.thenByDescending { it.granted }.thenBy { it.label })
    }

    /** Explicit user request only; no permission flags, signature grants or shared UID changes. */
    suspend fun changePermission(context: Context, pkg: String, permission: String, grant: Boolean): Boolean {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val safe = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
            if (!safe.matches(pkg) || !safe.matches(permission)) return@withContext false
            val entry = readPermissions(context, pkg).firstOrNull { it.name == permission && it.editable }
                ?: return@withContext false
            if (entry.granted == grant) return@withContext true
            if (!RootManager.refresh()) return@withContext false
            val user = context.packageManager.getPackageUid(pkg, 0) / 100000
            val action = if (grant) "grant" else "revoke"
            val result = RootShell.runScript(context, "privacy_permission_change.sh",
                "pm $action --user $user '$pkg' '$permission'")
            result.success && readPermissions(context, pkg).any { it.name == permission && it.granted == grant }
        }
    }

    @Suppress("DEPRECATION")
    suspend fun inspect(context: Context, pkg: String): Result {
        val pm = context.packageManager
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        val permissions = readPermissions(context, pkg)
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
