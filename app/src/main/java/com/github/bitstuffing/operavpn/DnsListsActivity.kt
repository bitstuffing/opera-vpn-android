package com.github.bitstuffing.operavpn

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.github.bitstuffing.operavpn.dns.DnsList
import com.github.bitstuffing.operavpn.dns.DnsLists
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Manage named local block lists and AdAway-style URL subscriptions. */
class DnsListsActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var emptyListsText: TextView
    private lateinit var adapter: ListAdapter
    private var entries: List<DnsList> = emptyList()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DnsLists.init(applicationContext)
        setContentView(R.layout.activity_dns_lists)
        applySystemBarInsets()

        listView = findViewById(R.id.listsList)
        emptyListsText = findViewById(R.id.emptyListsText)
        adapter = ListAdapter()
        listView.adapter = adapter
        listView.emptyView = emptyListsText

        findViewById<Button>(R.id.addLocalListButton).setOnClickListener { promptLocal() }
        findViewById<Button>(R.id.addRemoteListButton).setOnClickListener { promptRemote() }
        findViewById<Button>(R.id.refreshAllButton).setOnClickListener { refreshAll() }
        findViewById<Button>(R.id.listsBackButton).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun applySystemBarInsets() {
        val root = findViewById<View>(R.id.dnsListsRootContainer)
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
        entries = DnsLists.snapshot()
        adapter.notifyDataSetChanged()
        emptyListsText.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun styledInput(hintText: String, inputTypeFlag: Int, multiLine: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintText
            inputType = inputTypeFlag
            setTextColor(COLOR_PRIMARY)
            setHintTextColor(COLOR_SECONDARY)
            setBackgroundResource(R.drawable.bg_input_field)
            textSize = 14f
            if (multiLine) {
                gravity = Gravity.TOP or Gravity.START
                minLines = 7
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            } else {
                minHeight = dp(46f)
                setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            }
        }
    }

    private fun promptLocal() {
        val input = styledInput(getString(R.string.list_name_hint), InputType.TYPE_CLASS_TEXT)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_local_list)
            .setView(container)
            .setPositiveButton(R.string.add) { _, _ ->
                try {
                    val list = DnsLists.addLocal(input.text.toString())
                    toast(getString(R.string.list_created, list.name))
                    refresh()
                    showListActions(list)
                } catch (e: Exception) {
                    toast(e.message ?: getString(R.string.list_error_generic))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptRemote() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
        }
        val nameInput = styledInput(getString(R.string.list_name_hint), InputType.TYPE_CLASS_TEXT)
        val urlInput = styledInput(
            getString(R.string.list_url_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10f)
            }
        }
        container.addView(nameInput)
        container.addView(urlInput)
        AlertDialog.Builder(this)
            .setTitle(R.string.add_remote_list)
            .setView(container)
            .setPositiveButton(R.string.add) { _, _ ->
                try {
                    val list = DnsLists.addRemote(
                        nameInput.text.toString(),
                        urlInput.text.toString()
                    )
                    toast(getString(R.string.list_created, list.name))
                    refresh()
                    refresh(list)
                } catch (e: Exception) {
                    toast(e.message ?: getString(R.string.list_error_generic))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showListActions(list: DnsList) {
        val actions = mutableListOf(
            getString(R.string.toggle_list),
            getString(R.string.delete_list)
        )
        if (list.isRemote) {
            actions.add(0, getString(R.string.update_list))
        } else {
            actions.add(0, getString(R.string.edit_domains))
        }
        AlertDialog.Builder(this)
            .setTitle(list.name)
            .setMessage(listInfo(list))
            .setItems(actions.toTypedArray()) { dialog, which ->
                when (actions[which]) {
                    getString(R.string.edit_domains) -> promptDomains(list)
                    getString(R.string.update_list) -> refresh(list)
                    getString(R.string.toggle_list) -> {
                        DnsLists.setEnabled(list.id, !list.enabled)
                        refresh()
                    }
                    getString(R.string.delete_list) -> confirmDelete(list)
                }
                dialog.dismiss()
            }
            .show()
    }

    private fun promptDomains(list: DnsList) {
        val input = styledInput(
            getString(R.string.list_domains_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            multiLine = true
        ).apply {
            setText(list.domains.sorted().joinToString("\n"))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(4f))
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.edit_domains))
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val count = DnsLists.updateDomains(list.id, input.text.toString())
                toast(getString(R.string.list_domains_saved, count))
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(list: DnsList) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_list)
            .setMessage(getString(R.string.confirm_delete_list, list.name))
            .setPositiveButton(R.string.delete) { _, _ ->
                DnsLists.remove(list.id)
                toast(getString(R.string.list_deleted, list.name))
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refresh(list: DnsList) {
        toast(getString(R.string.refreshing_list, list.name))
        Thread {
            val error = DnsLists.refresh(list.id)
            runOnUiThread {
                refresh()
                if (error.isEmpty()) {
                    toast(getString(R.string.list_updated, list.name))
                } else {
                    toast(getString(R.string.list_error, error))
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun refreshAll() {
        toast(getString(R.string.refreshing_all))
        Thread {
            val errors = DnsLists.refreshAll().filterValues { it.isNotEmpty() }
            runOnUiThread {
                refresh()
                if (errors.isEmpty()) {
                    toast(getString(R.string.all_lists_updated))
                } else {
                    toast(getString(R.string.list_error, errors.values.first()))
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun listInfo(list: DnsList): String = buildString {
        append(getString(R.string.list_domains_count, list.domains.size)).append('\n')
        if (list.isRemote) {
            append(list.url).append('\n')
        }
        if (list.updatedAt > 0) {
            append(getString(R.string.list_updated_at, timeFormat.format(Date(list.updatedAt))))
                .append('\n')
        }
        if (list.error.isNotBlank()) {
            append(getString(R.string.list_error, list.error))
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private inner class ListAdapter : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): DnsList = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val list = getItem(position)
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@DnsListsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_input_field)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                layoutParams = AbsListView.LayoutParams(
                    AbsListView.LayoutParams.MATCH_PARENT,
                    AbsListView.LayoutParams.WRAP_CONTENT
                )
            }
            row.removeAllViews()

            val headerRow = LinearLayout(this@DnsListsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val title = TextView(this@DnsListsActivity).apply {
                text = if (list.isRemote) "${list.name} · URL" else list.name
                setTextColor(COLOR_PRIMARY)
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = dp(8f)
                }
            }

            val badge = TextView(this@DnsListsActivity).apply {
                text = if (list.enabled) getString(R.string.list_state_on) else getString(R.string.list_state_off)
                textSize = 11f
                setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                if (list.enabled) {
                    setBackgroundResource(R.drawable.bg_pill_allowed)
                    setTextColor(COLOR_ENABLED_TEXT)
                } else {
                    setBackgroundResource(R.drawable.bg_pill_blocked)
                    setTextColor(COLOR_DISABLED_TEXT)
                }
            }

            headerRow.addView(title)
            headerRow.addView(badge)

            val detail = TextView(this@DnsListsActivity).apply {
                text = getString(
                    R.string.list_row_detail,
                    list.domains.size,
                    if (list.enabled) getString(R.string.list_state_on) else getString(R.string.list_state_off)
                )
                setTextColor(COLOR_SECONDARY)
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(3f)
                }
            }

            val actions = LinearLayout(this@DnsListsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8f)
                }
            }

            fun actionButton(label: String, danger: Boolean = false, marginEndDp: Float = 6f, onClick: () -> Unit): Button {
                return Button(this@DnsListsActivity).apply {
                    text = label
                    textSize = 11f
                    isAllCaps = false
                    stateListAnimator = null
                    backgroundTintList = null
                    minimumWidth = 0
                    minimumHeight = dp(34f)
                    setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                    if (danger) {
                        setBackgroundResource(R.drawable.bg_danger_button)
                        setTextColor(COLOR_DANGER_TEXT)
                    } else {
                        setBackgroundResource(R.drawable.bg_secondary_button)
                        setTextColor(COLOR_BUTTON_TEXT)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        marginEnd = dp(marginEndDp)
                    }
                    setOnClickListener { onClick() }
                }
            }

            val edit = actionButton(
                label = getString(if (list.isRemote) R.string.update_list else R.string.edit_domains),
                onClick = { if (list.isRemote) refresh(list) else promptDomains(list) }
            )
            val toggle = actionButton(
                label = getString(if (list.enabled) R.string.disable_list else R.string.enable_list),
                onClick = {
                    DnsLists.setEnabled(list.id, !list.enabled)
                    refresh()
                }
            )
            val delete = actionButton(
                label = getString(R.string.delete),
                danger = true,
                marginEndDp = 0f,
                onClick = { confirmDelete(list) }
            )

            actions.addView(edit)
            actions.addView(toggle)
            actions.addView(delete)

            row.addView(headerRow)
            row.addView(detail)
            row.addView(actions)
            row.setOnClickListener { showListActions(list) }
            return row
        }
    }

    private companion object {
        const val COLOR_PRIMARY = 0xFFFFFFFF.toInt()
        const val COLOR_SECONDARY = 0xFF94A3B8.toInt()
        const val COLOR_BUTTON_TEXT = 0xFFE2E8F0.toInt()
        const val COLOR_DANGER_TEXT = 0xFFFCA5A5.toInt()
        const val COLOR_ENABLED_TEXT = 0xFF86EFAC.toInt()
        const val COLOR_DISABLED_TEXT = 0xFFFCA5A5.toInt()
    }
}
