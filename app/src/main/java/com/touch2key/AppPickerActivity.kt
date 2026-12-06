package com.touch2key

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class AppPickerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PACKAGE_NAME = "package_name"
    }

    private data class AppItem(val label: String, val packageName: String)

    private lateinit var adapter: AppsAdapter
    private var allApps: List<AppItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_picker)

        val recycler = findViewById<RecyclerView>(R.id.recyclerApps)
        val editSearch = findViewById<EditText>(R.id.editAppSearch)

        adapter = AppsAdapter { item ->
            val data = Intent().putExtra(EXTRA_PACKAGE_NAME, item.packageName)
            setResult(Activity.RESULT_OK, data)
            finish()
        }
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        allApps = loadApps()
        adapter.submit(allApps)

        editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                val filtered = if (q.isEmpty()) allApps else allApps.filter {
                    it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
                adapter.submit(filtered)
            }
        })
    }

    private fun loadApps(): List<AppItem> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, PackageManager.GET_META_DATA)
        val items = resolved.map {
            val label = it.loadLabel(pm)?.toString() ?: it.activityInfo.packageName
            val pkg = it.activityInfo.packageName
            AppItem(label, pkg)
        }.distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }

        // Ensure N3Rally preset appears even if not launchable-listed for some reason.
        val preset = "com.nae3.N3tRally"
        return if (items.any { it.packageName == preset }) items else listOf(AppItem("N3Rally (preset)", preset)) + items
    }

    private class AppsAdapter(
        private val onClick: (AppItem) -> Unit
    ) : RecyclerView.Adapter<AppsAdapter.VH>() {
        private val items = mutableListOf<AppItem>()

        fun submit(list: List<AppItem>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
            return VH(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.label.text = item.label
            holder.pkg.text = item.packageName
            holder.itemView.setOnClickListener { onClick(item) }
        }

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.textAppLabel)
            val pkg: TextView = view.findViewById(R.id.textAppPackage)
        }
    }
}
