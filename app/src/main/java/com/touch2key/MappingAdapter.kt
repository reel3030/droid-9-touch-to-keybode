package com.touch2key

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class MappingAdapter(
    private val onToggle: (index: Int, enabled: Boolean) -> Unit,
    private val onEdit: (index: Int) -> Unit
) : RecyclerView.Adapter<MappingAdapter.VH>() {

    private val items = mutableListOf<KeyMapping>()

    fun submit(list: List<KeyMapping>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_mapping, parent, false)
        return VH(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.textName.text = if (item.name.isBlank()) "(無名)" else item.name
        val keyLabel = if (item.keyCode != 0) android.view.KeyEvent.keyCodeToString(item.keyCode) else "keyCode=0"
        holder.textDetail.text = "$keyLabel / scanCode=${item.scanCode}  ->  X=${item.x}, Y=${item.y}"

        // Avoid triggering listener when recycling.
        holder.checkEnabled.setOnCheckedChangeListener(null)
        holder.checkEnabled.isChecked = item.enabled
        holder.checkEnabled.setOnCheckedChangeListener { _, isChecked ->
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onToggle(pos, isChecked)
            }
        }

        holder.btnEdit.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onEdit(pos)
            }
        }
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onEdit(pos)
            }
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val checkEnabled: CheckBox = view.findViewById(R.id.checkEnabled)
        val textName: TextView = view.findViewById(R.id.textMappingName)
        val textDetail: TextView = view.findViewById(R.id.textMappingDetail)
        val btnEdit: Button = view.findViewById(R.id.btnEditMapping)
    }
}
