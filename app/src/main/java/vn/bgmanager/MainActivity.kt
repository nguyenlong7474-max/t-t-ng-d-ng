package vn.bgmanager

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/** Chạy lệnh shell (quyền shell) qua Shizuku. Trả về null nếu lỗi hoặc quá thời gian. */
object Sh {
    fun ready(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) { false }

    fun run(cmd: String, timeoutMs: Long = 15000): String? = try {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
        val sb = StringBuilder()
        val reader = thread(isDaemon = true) {
            try { sb.append(p.inputStream.bufferedReader().readText()) } catch (e: Throwable) { }
        }
        reader.join(timeoutMs)          // không bao giờ chờ vô hạn
        val done = !reader.isAlive
        try { p.destroy() } catch (e: Throwable) { }
        if (done) sb.toString() else null
    } catch (e: Throwable) { null }
}

class MainActivity : Activity() {

    enum class Tag(val label: String, val color: Int) {
        SUGGEST("Nên tắt", 0xFFC62828.toInt()),
        RECENT("Vừa dùng", 0xFF2E7D32.toInt()),
        SYSTEM("Hệ thống", 0xFF757575.toInt()),
        KEEP("Giữ lại", 0xFF1565C0.toInt())
    }

    class Row(
        val pkg: String, val label: String, val ramMb: Int, val tag: Tag,
        val restricted: Boolean, val userProt: Boolean, var checked: Boolean
    ) {
        /** Ứng dụng hệ thống/quan trọng: không cho tắt hay hạn chế. */
        val locked: Boolean get() = tag == Tag.SYSTEM || (tag == Tag.KEEP && !userProt)
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var tvStatus: TextView
    private lateinit var tvSummary: TextView
    private lateinit var btnKill: Button
    private lateinit var listView: ListView
    private val rows = ArrayList<Row>()
    private val icons = HashMap<String, Drawable?>()
    @Volatile private var busy = false

    private val binderL = Shizuku.OnBinderReceivedListener { runOnUiThread { updateStatus(); scan() } }
    private val deadL = Shizuku.OnBinderDeadListener { runOnUiThread { updateStatus() } }
    private val permL = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { updateStatus(); scan() } }

    // ---------------------------------------------------------------- UI

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val rowAdapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int): Any = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, cv: View?, p: ViewGroup?): View {
            val r = rows[i]
            val g = (cv ?: makeRow()) as LinearLayout
            (g.getChildAt(0) as CheckBox).isChecked = r.checked
            (g.getChildAt(1) as ImageView).setImageDrawable(icons[r.pkg])
            val col = g.getChildAt(2) as LinearLayout
            (col.getChildAt(0) as TextView).text = r.label
            (col.getChildAt(1) as TextView).apply {
                text = r.tag.label + (if (r.restricted) " • Đã hạn chế nền" else "") + " • " + r.pkg
                setTextColor(r.tag.color)
            }
            (g.getChildAt(3) as TextView).text = if (r.ramMb > 0) "${r.ramMb} MB" else ""
            return g
        }
    }

    private fun makeRow(): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(8), dp(8), dp(8))

        val cb = CheckBox(this)
        cb.isClickable = false
        cb.isFocusable = false

        val ic = ImageView(this)
        val icLp = LinearLayout.LayoutParams(dp(40), dp(40))
        icLp.setMargins(dp(4), 0, dp(12), 0)
        ic.layoutParams = icLp

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        val name = TextView(this)
        name.textSize = 16f; name.maxLines = 1; name.ellipsize = TextUtils.TruncateAt.END
        val sub = TextView(this)
        sub.textSize = 12f; sub.maxLines = 1; sub.ellipsize = TextUtils.TruncateAt.END
        col.addView(name); col.addView(sub)

        val ram = TextView(this)
        ram.textSize = 14f
        ram.setPadding(dp(8), 0, 0, 0)

        row.addView(cb); row.addView(ic); row.addView(col); row.addView(ram)
        return row
    }

    private fun makeButton(t: String, f: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.isAllCaps = false
        b.setOnClickListener { f() }
        b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        return b
    }

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(16), dp(16), dp(16))

        tvStatus = TextView(this)
        tvStatus.textSize = 15f
        tvSummary = TextView(this)
        tvSummary.textSize = 13f
        tvSummary.setPadding(0, dp(6), 0, dp(6))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.addView(makeButton("Shizuku") { setupShizuku() })
        bar.addView(makeButton("Quyền thống kê") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
        bar.addView(makeButton("Quét lại") { scan() })

        listView = ListView(this)
        listView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        listView.adapter = rowAdapter
        listView.setOnItemClickListener { _, _, i, _ ->
            val r = rows[i]
            if (r.tag == Tag.KEEP || r.tag == Tag.SYSTEM) {
                toast("Ứng dụng được giữ lại, không thể chọn. Nhấn giữ để xem tuỳ chọn.")
            } else {
                r.checked = !r.checked
                rowAdapter.notifyDataSetChanged()
                updateButtons()
            }
        }
        listView.setOnItemLongClickListener { _, _, i, _ -> menu(rows[i]); true }

        btnKill = Button(this)
        btnKill.isAllCaps = false
        btnKill.setOnClickListener { confirmKill() }

        root.addView(tvStatus); root.addView(bar); root.addView(tvSummary)
        root.addView(listView); root.addView(btnKill)
        setContentView(root)
        updateButtons()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun updateStatus() {
        if (Sh.ready()) {
            tvStatus.text = "● Shizuku sẵn sàng — quét và tắt đầy đủ"
            tvStatus.setTextColor(0xFF2E7D32.toInt())
        } else {
            tvStatus.text = "● Chưa có Shizuku — chế độ hạn chế (nhấn nút Shizuku để thiết lập)"
            tvStatus.setTextColor(0xFFC62828.toInt())
        }
    }

    private fun updateButtons() {
        val n = rows.count { it.checked }
        btnKill.text = "Tắt $n ứng dụng đã chọn"
        btnKill.isEnabled = n > 0
        val mb = rows.filter { it.checked }.sumOf { it.ramMb }
        val sug = rows.count { it.tag == Tag.SUGGEST }
        tvSummary.text = "${rows.size} ứng dụng đang chạy nền • $sug đề xuất tắt" +
            (if (mb > 0) " • giải phóng ~$mb MB" else "") +
            "\nChạm để chọn/bỏ chọn • Nhấn giữ để bảo vệ, hạn chế nền, xem thông tin"
    }

    // ---------------------------------------------------------------- Lifecycle

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = getSharedPreferences("p", MODE_PRIVATE)
        buildUi()
        try {
            Shizuku.addBinderReceivedListenerSticky(binderL)
            Shizuku.addBinderDeadListener(deadL)
            Shizuku.addRequestPermissionResultListener(permL)
        } catch (e: Throwable) { }
    }

    override fun onResume() {
        super.onResume()
        updateStatus(); scan()
    }

    override fun onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(binderL)
            Shizuku.removeBinderDeadListener(deadL)
            Shizuku.removeRequestPermissionResultListener(permL)
        } catch (e: Throwable) { }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Shizuku setup

    private fun setupShizuku() {
        val installed = try { packageManager.getPackageInfo(SHIZUKU, 0); true } catch (e: Exception) { false }
        try {
            when {
                !installed -> {
                    toast("Hãy cài Shizuku (bản mới nhất) rồi quay lại")
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku/releases")))
                }
                !Shizuku.pingBinder() -> {
                    toast("Mở Shizuku → Start (qua Gỡ lỗi không dây), rồi quay lại")
                    packageManager.getLaunchIntentForPackage(SHIZUKU)?.let { startActivity(it) }
                }
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Shizuku.requestPermission(1)
                else -> toast("Shizuku đã sẵn sàng")
            }
        } catch (e: Throwable) { toast(e.message ?: "Lỗi") }
    }

    // ---------------------------------------------------------------- Scan

    @Suppress("DEPRECATION")
    private fun hasUsage(): Boolean = try {
        val a = getSystemService(AppOpsManager::class.java)
        a.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) ==
            AppOpsManager.MODE_ALLOWED
    } catch (e: Throwable) { false }

    private fun uidOf(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        val m = Regex("u(\\d+)_a(\\d+)").matchEntire(s) ?: return null
        return m.groupValues[1].toInt() * 100000 + 10000 + m.groupValues[2].toInt()
    }

    /** Gói quan trọng của hệ thống: không bao giờ cho tắt. */
    private fun critical(p: String): Boolean =
        p == "android" ||
            (p.startsWith("com.android.") && p != "com.android.chrome") ||
            p.startsWith("com.google.android.gms") ||
            p.startsWith("com.google.android.gsf") ||
            p.startsWith("com.google.android.permissioncontroller") ||
            p.startsWith("com.google.android.packageinstaller") ||
            p.startsWith("com.qualcomm") || p.startsWith("com.mediatek") ||
            p.contains("clock") || p.contains("alarm")   // tắt sẽ làm báo thức không kêu

    /** Các gói đang đảm nhiệm vai trò hệ thống đối với người dùng. */
    private fun roleProtected(): Set<String> {
        val s = HashSet<String>()
        s.add(SHIZUKU); s.add(packageName)
        try {
            getSystemService(InputMethodManager::class.java).enabledInputMethodList.forEach { s.add(it.packageName) }
        } catch (e: Throwable) { }
        try {
            val home = packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
            )
            home?.activityInfo?.packageName?.let { s.add(it) }
        } catch (e: Throwable) { }
        try {
            getSystemService(DevicePolicyManager::class.java).activeAdmins?.forEach { s.add(it.packageName) }
        } catch (e: Throwable) { }
        listOf("enabled_accessibility_services", "enabled_notification_listeners").forEach { k ->
            try {
                Settings.Secure.getString(contentResolver, k)?.split(":")?.forEach { c ->
                    ComponentName.unflattenFromString(c)?.packageName?.let { s.add(it) }
                }
            } catch (e: Throwable) { }
        }
        return s
    }

    private fun scan() {
        if (busy) return
        busy = true
        tvSummary.text = "Đang quét…"
        thread {
            try {
                val shell = Sh.ready()
                val pm = packageManager
                val now = System.currentTimeMillis()
                val roles = roleProtected()
                val userProt = prefs.getStringSet("prot", emptySet())!!.toSet()
                val restr = prefs.getStringSet("restr", emptySet())!!.toSet()
                val usage = hasUsage()

                val last = HashMap<String, Long>()
                if (usage) {
                    val usm = getSystemService(UsageStatsManager::class.java)
                    usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 7 * 86400000L, now).forEach {
                        if (it.lastTimeUsed > (last[it.packageName] ?: 0L)) last[it.packageName] = it.lastTimeUsed
                    }
                }

                val ramKb = HashMap<Int, Int>()
                if (shell) {
                    val ps = Sh.run("ps -A -o UID,RSS,NAME")
                    if (ps == null) {
                        runOnUiThread {
                            rows.clear(); rowAdapter.notifyDataSetChanged(); updateButtons()
                            tvSummary.text = "Không chạy được lệnh qua Shizuku. Hãy Start lại Shizuku rồi bấm Quét lại."
                        }
                        return@thread
                    }
                    ps.lineSequence().drop(1).forEach { l ->
                        val t = l.trim().split(Regex("\\s+"))
                        if (t.size >= 3) {
                            val uid = uidOf(t[0]); val rss = t[1].toIntOrNull()
                            if (uid != null && rss != null && uid % 100000 >= 10000)
                                ramKb[uid] = (ramKb[uid] ?: 0) + rss
                        }
                    }
                }

                val out = ArrayList<Row>()
                val newIcons = HashMap<String, Drawable?>()
                for (ai in pm.getInstalledApplications(0)) {
                    val p = ai.packageName
                    if (p == packageName) continue
                    val sys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val updated = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                    if (sys && pm.getLaunchIntentForPackage(p) == null) continue   // bỏ qua dịch vụ hệ thống

                    val running = if (shell) ramKb.containsKey(ai.uid) else (last[p] ?: 0L) > now - 86400000L
                    if (!running) continue

                    val up = p in userProt
                    val tag = when {
                        up -> Tag.KEEP
                        p in roles || critical(p) -> Tag.KEEP
                        sys && !updated -> Tag.SYSTEM
                        usage && (last[p]?.let { now - it < 30 * 60000L } == true) -> Tag.RECENT
                        else -> Tag.SUGGEST
                    }
                    out.add(Row(p, ai.loadLabel(pm).toString(), (ramKb[ai.uid] ?: 0) / 1024,
                        tag, p in restr, up, tag == Tag.SUGGEST))
                    newIcons[p] = try { pm.getApplicationIcon(p) } catch (e: Throwable) { null }
                }
                out.sortWith(compareBy<Row>({ it.tag.ordinal }, { -it.ramMb }, { it.label.lowercase() }))

                runOnUiThread {
                    icons.clear(); icons.putAll(newIcons)
                    rows.clear(); rows.addAll(out)
                    rowAdapter.notifyDataSetChanged()
                    updateButtons()
                    if (rows.isEmpty()) tvSummary.text =
                        if (shell) "Không có ứng dụng nào đang chạy nền."
                        else "Cần bật Shizuku hoặc cấp quyền \"Thống kê\" để quét."
                }
            } catch (e: Throwable) {
                runOnUiThread { tvSummary.text = "Lỗi khi quét: ${e.message}" }
            } finally {
                busy = false
            }
        }
    }

    // ---------------------------------------------------------------- Actions

    private fun confirmKill() {
        val sel = rows.filter { it.checked && !it.locked }
        if (sel.isEmpty()) return
        val names = sel.take(12).joinToString("\n") { "• " + it.label } + if (sel.size > 12) "\n…" else ""
        AlertDialog.Builder(this)
            .setTitle("Tắt ${sel.size} ứng dụng?")
            .setMessage(names + "\n\nỨng dụng bị buộc dừng; báo thức, nhắc việc và thông báo của chúng " +
                "sẽ tạm ngưng cho đến khi bạn mở lại ứng dụng đó. Dữ liệu không bị xoá.")
            .setPositiveButton("Tắt") { _, _ -> killAll(sel.map { it.pkg }) }
            .setNegativeButton("Huỷ", null)
            .show()
    }

    private fun killAll(pkgs: List<String>) {
        tvSummary.text = "Đang tắt ${pkgs.size} ứng dụng…"
        thread {
            try {
                var ok = true
                if (Sh.ready()) {
                    ok = Sh.run(pkgs.joinToString("; ") { "am force-stop $it" }, 30000) != null
                } else {
                    val am = getSystemService(ActivityManager::class.java)
                    pkgs.forEach { am.killBackgroundProcesses(it) }
                }
                runOnUiThread {
                    toast(if (ok) "Đã tắt ${pkgs.size} ứng dụng" else "Lệnh Shizuku không phản hồi")
                    scan()
                }
            } catch (e: Throwable) {
                runOnUiThread { toast("Lỗi: ${e.message}"); scan() }
            }
        }
    }

    private fun setPref(key: String, v: String, on: Boolean) {
        val s = HashSet(prefs.getStringSet(key, emptySet())!!)
        if (on) s.add(v) else s.remove(v)
        prefs.edit().putStringSet(key, s).apply()
    }

    private fun restrict(pkg: String, on: Boolean) {
        if (!Sh.ready()) { toast("Cần bật Shizuku để dùng tính năng này"); return }
        thread {
            val mode = if (on) "ignore" else "default"
            val cmd = "cmd appops set $pkg RUN_ANY_IN_BACKGROUND $mode; " +
                "cmd appops set $pkg RUN_IN_BACKGROUND $mode" + if (on) "; am force-stop $pkg" else ""
            val ok = Sh.run(cmd) != null
            if (ok) setPref("restr", pkg, on)
            runOnUiThread {
                toast(if (!ok) "Lệnh Shizuku không phản hồi" else if (on) "Đã hạn chế chạy nền" else "Đã bỏ hạn chế")
                scan()
            }
        }
    }

    private fun menu(r: Row) {
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        if (!r.locked) {
            if (!r.userProt) {
                labels.add("Tắt ngay"); acts.add { confirmOne(r) }
            }
            if (r.userProt) {
                labels.add("Bỏ bảo vệ"); acts.add { setPref("prot", r.pkg, false); scan() }
            } else {
                labels.add("Bảo vệ (không đề xuất tắt)"); acts.add { setPref("prot", r.pkg, true); scan() }
                if (r.restricted) {
                    labels.add("Bỏ hạn chế chạy nền"); acts.add { restrict(r.pkg, false) }
                } else {
                    labels.add("Hạn chế chạy nền (cần Shizuku)"); acts.add { restrict(r.pkg, true) }
                }
            }
        }
        labels.add("Thông tin ứng dụng")
        acts.add { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${r.pkg}"))) }
        AlertDialog.Builder(this).setTitle(r.label)
            .setItems(labels.toTypedArray()) { _, w -> acts[w]() }
            .show()
    }

    private fun confirmOne(r: Row) {
        AlertDialog.Builder(this)
            .setTitle("Tắt ${r.label}?")
            .setMessage("Ứng dụng bị buộc dừng; báo thức, nhắc việc và thông báo của nó tạm ngưng cho đến khi bạn mở lại.")
            .setPositiveButton("Tắt") { _, _ -> killAll(listOf(r.pkg)) }
            .setNegativeButton("Huỷ", null)
            .show()
    }

    companion object { const val SHIZUKU = "moe.shizuku.privileged.api" }
}
