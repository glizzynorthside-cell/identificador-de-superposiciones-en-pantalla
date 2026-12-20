package com.glizzyto.auditor

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

data class OverlayApp(
    val label: String,
    val pkg: String,
    val isSystem: Boolean,
    val active: Boolean
)

class MainActivity : Activity() {

    private val overlayPerm = "android.permission.SYSTEM_ALERT_WINDOW"
    private val overlayOp = "android:system_alert_window"

    private lateinit var pm: PackageManager
    private lateinit var appOps: AppOpsManager
    private lateinit var summary: TextView
    private lateinit var adapter: RowAdapter

    private val all = mutableListOf<OverlayApp>()
    private val shown = mutableListOf<OverlayApp>()
    private var showInactive = false
    private var showSystem = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pm = packageManager
        appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }

        summary = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(summary)

        val cbInactive = CheckBox(this).apply {
            text = "Mostrar también apps sin permiso activo"
            setOnCheckedChangeListener { _, checked ->
                showInactive = checked
                applyFilter()
            }
        }
        val cbSystem = CheckBox(this).apply {
            text = "Incluir apps del sistema"
            setOnCheckedChangeListener { _, checked ->
                showSystem = checked
                applyFilter()
            }
        }
        val btnSystem = Button(this).apply {
            text = "Abrir lista del sistema"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        }
        root.addView(cbInactive)
        root.addView(cbSystem)
        root.addView(btnSystem)

        val hint = TextView(this).apply {
            text = "Toca una app para abrir su pantalla de permiso y quitarle \"Mostrar sobre otras apps\"."
            textSize = 13f
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(hint)

        adapter = RowAdapter()
        val list = ListView(this).apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                openOverlaySettings(shown[position].pkg)
            }
        }
        root.addView(
            list,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        Thread {
            val result = scan()
            runOnUiThread {
                all.clear()
                all.addAll(result)
                applyFilter()
            }
        }.start()
    }

    private fun scan(): List<OverlayApp> {
        val flags = PackageManager.GET_PERMISSIONS
        val packages: List<PackageInfo> = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        }

        val out = mutableListOf<OverlayApp>()
        for (info in packages) {
            if (info.packageName == packageName) continue
            val declared = info.requestedPermissions?.contains(overlayPerm) == true
            if (!declared) continue
            val ai = info.applicationInfo ?: continue

            val label = try {
                pm.getApplicationLabel(ai).toString()
            } catch (e: Exception) {
                info.packageName
            }
            val isSystem =
                (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

            out.add(OverlayApp(label, info.packageName, isSystem, canDrawOver(info.packageName, ai.uid)))
        }
        return out
    }

    private fun canDrawOver(pkg: String, uid: Int): Boolean {
        val mode = try {
            if (Build.VERSION.SDK_INT >= 29) {
                appOps.unsafeCheckOpNoThrow(overlayOp, uid, pkg)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(overlayOp, uid, pkg)
            }
        } catch (e: Exception) {
            AppOpsManager.MODE_DEFAULT
        }
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT ->
                pm.checkPermission(overlayPerm, pkg) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }

    private fun applyFilter() {
        shown.clear()
        shown.addAll(
            all.filter { (showSystem || !it.isSystem) && (showInactive || it.active) }
                .sortedWith(compareByDescending<OverlayApp> { it.active }.thenBy { it.label.lowercase() })
        )
        val activeCount = all.count { it.active && (showSystem || !it.isSystem) }
        summary.text = if (activeCount == 0) {
            "Ninguna app puede dibujar sobre tu juego"
        } else {
            "$activeCount app(s) pueden dibujar sobre tu juego"
        }
        adapter.notifyDataSetChanged()
    }

    private fun openOverlaySettings(pkg: String) {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))
            )
        } catch (e: Exception) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                )
            } catch (e2: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    private inner class RowAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row: LinearLayout
            if (convertView is LinearLayout) {
                row = convertView
            } else {
                row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                    addView(TextView(this@MainActivity).apply {
                        textSize = 16f
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(TextView(this@MainActivity).apply { textSize = 12f })
                    addView(TextView(this@MainActivity).apply { textSize = 13f })
                }
            }
            val item = shown[position]
            (row.getChildAt(0) as TextView).text = item.label
            (row.getChildAt(1) as TextView).text = item.pkg
            val status = row.getChildAt(2) as TextView
            if (item.active) {
                status.text = "Puede superponerse. Toca para quitar el permiso"
                status.setTextColor(0xFFC62828.toInt())
            } else {
                status.text = "Sin permiso activo"
                status.setTextColor(0xFF757575.toInt())
            }
            return row
        }
    }
}
