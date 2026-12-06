package com.github.bitstuffing.operavpn

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.github.bitstuffing.operavpn.dns.DnsLog
import com.github.bitstuffing.operavpn.dns.DnsSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DnsLogActivity : Activity() {

    private lateinit var logList: ListView
    private lateinit var emptyLogText: TextView
    private lateinit var logSummaryText: TextView
    private lateinit var adapter: LogAdapter
    private var entries: List<DnsLog.Entry> = emptyList()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        DnsSettings.init(applicationContext)
        DnsLog.init(applicationContext)

        setContentView(R.layout.activity_dns_log)
        applySystemBarInsets()

        logList = findViewById(R.id.logList)
        emptyLogText = findViewById(R.id.emptyLogText)
        logSummaryText = findViewById(R.id.logSummaryText)
        adapter = LogAdapter()
        logList.adapter = adapter
        logList.emptyView = emptyLogText
        logList.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            showEntryActions(entries.getOrNull(position) ?: return@OnItemClickListener)
        }

        findViewById<Button>(R.id.refreshLogButton).setOnClickListener { refresh() }
        findViewById<Button>(R.id.clearLogButton).setOnClickListener { confirmClear() }
        findViewById<Button>(R.id.logBackButton).setOnClickListener { finish() }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun applySystemBarInsets() {
        val root = findViewById<View>(R.id.dnsLogRootContainer)
        val basePadding = dp(20f)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val topInset = maxOf(
                insets.getInsets(WindowInsets.Type.statusBars()).top,
                insets.getInsets(WindowInsets.Type.displayCutout()).top
            )
            val bottomInset = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            root.setPadding(
                basePadding,
                basePadding + topInset,
                basePadding,
                basePadding + bottomInset
            )
            insets
        }
        root.requestApplyInsets()
    }

    private fun refresh() {
        entries = DnsLog.snapshot()
        val stats = DnsLog.stats()
        logSummaryText.text = getString(R.string.dns_stats, stats.blocked, stats.allowed)
        adapter.notifyDataSetChanged()
        emptyLogText.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun formatMeta(entry: DnsLog.Entry): String {
        val time = synchronized(timeFormat) { timeFormat.format(Date(entry.time)) }
        return if (entry.detail.isBlank()) {
            "$time · ${entry.type}"
        } else {
            "$time · ${entry.type} · ${entry.detail}"
        }
    }

    private fun showEntryActions(entry: DnsLog.Entry) {
        val domain = entry.domain
        val actions = arrayOf(
            getString(R.string.block_domain),
            getString(R.string.allow_domain),
            getString(R.string.copy_domain),
            getString(R.string.cancel)
        )
        AlertDialog.Builder(this)
            .setTitle(domain)
            .setItems(actions) { dialog, which ->
                when (which) {
                    0 -> {
                        DnsSettings.addBlockRule(domain)
                        toast(getString(R.string.rule_added, domain))
                    }
                    1 -> {
                        DnsSettings.addAllowRule(domain)
                        toast(getString(R.string.rule_allowed, domain))
                    }
                    2 -> {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.clip_label), domain))
                        toast(getString(R.string.domain_copied, domain))
                    }
                }
                dialog.dismiss()
            }
            .show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_log)
            .setMessage(R.string.confirm_clear_log)
            .setPositiveButton(R.string.clear) { _, _ ->
                DnsLog.clear()
                refresh()
                toast(getString(R.string.log_cleared))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private inner class LogAdapter : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): DnsLog.Entry = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = getItem(position)
            val isBlocked = entry.decision.equals("BLOCK", ignoreCase = true) ||
                entry.decision.equals("BLOCKED", ignoreCase = true)

            val row = (convertView as? LinearLayout) ?: LinearLayout(this@DnsLogActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input_field)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = AbsListViewLayoutParams()
            }
            row.removeAllViews()

            val textCol = LinearLayout(this@DnsLogActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = dp(10f)
                }
            }

            val domainView = TextView(this@DnsLogActivity).apply {
                text = entry.domain
                setTextColor(COLOR_PRIMARY)
                textSize = 14f
            }

            val metaView = TextView(this@DnsLogActivity).apply {
                text = formatMeta(entry)
                setTextColor(COLOR_SECONDARY)
                textSize = 12f
            }

            textCol.addView(domainView)
            textCol.addView(metaView)

            val badgeView = TextView(this@DnsLogActivity).apply {
                text = entry.decision
                textSize = 11f
                setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                if (isBlocked) {
                    setBackgroundResource(R.drawable.bg_pill_blocked)
                    setTextColor(COLOR_BLOCKED_TEXT)
                } else {
                    setBackgroundResource(R.drawable.bg_pill_allowed)
                    setTextColor(COLOR_ALLOWED_TEXT)
                }
            }

            row.addView(textCol)
            row.addView(badgeView)
            return row
        }

        private fun AbsListViewLayoutParams() = android.widget.AbsListView.LayoutParams(
            android.widget.AbsListView.LayoutParams.MATCH_PARENT,
            android.widget.AbsListView.LayoutParams.WRAP_CONTENT
        )
    }

    private companion object {
        const val COLOR_PRIMARY = 0xFFFFFFFF.toInt()
        const val COLOR_SECONDARY = 0xFF94A3B8.toInt()
        const val COLOR_BLOCKED_TEXT = 0xFFFCA5A5.toInt()
        const val COLOR_ALLOWED_TEXT = 0xFF86EFAC.toInt()
    }
}
