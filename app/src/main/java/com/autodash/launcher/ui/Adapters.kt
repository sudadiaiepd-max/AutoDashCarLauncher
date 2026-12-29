package com.autodash.launcher.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.autodash.launcher.data.AppEntry
import com.autodash.launcher.data.PlaceResult
import com.autodash.launcher.databinding.ItemAppDrawerBinding
import com.autodash.launcher.databinding.ItemQuickAppBinding
import com.autodash.launcher.databinding.ItemSearchResultBinding
import com.autodash.launcher.nav.NavigationService

class SearchResultAdapter(
    private val onNavigateClick: (PlaceResult) -> Unit
) : RecyclerView.Adapter<SearchResultAdapter.VH>() {

    private var items: List<PlaceResult> = emptyList()

    fun submitList(newItems: List<PlaceResult>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSearchResultBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.tvPlaceName.text = item.name
        holder.binding.tvPlaceAddress.text = item.address
        holder.binding.tvPlaceDistance.text = item.distanceMeters?.let {
            "Jarak: ${NavigationService.formatDistance(it)}"
        } ?: String.format("%.4f, %.4f", item.lat, item.lon)

        holder.binding.btnNavigateItem.setOnClickListener { onNavigateClick(item) }
        holder.binding.root.setOnClickListener { onNavigateClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemSearchResultBinding) : RecyclerView.ViewHolder(binding.root)
}

class AppDrawerAdapter(
    private val onLaunch: (AppEntry) -> Unit,
    private val onLongPress: (AppEntry) -> Unit
) : RecyclerView.Adapter<AppDrawerAdapter.VH>() {

    private var items: List<AppEntry> = emptyList()

    fun submitList(newItems: List<AppEntry>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemAppDrawerBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.ivAppIcon.setImageDrawable(item.icon)
        holder.binding.tvAppName.text = item.label
        holder.binding.root.setOnClickListener { onLaunch(item) }
        holder.binding.root.setOnLongClickListener {
            onLongPress(item)
            true
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemAppDrawerBinding) : RecyclerView.ViewHolder(binding.root)
}

class QuickAppAdapter(
    private val onLaunch: (AppEntry) -> Unit
) : RecyclerView.Adapter<QuickAppAdapter.VH>() {

    private var items: List<AppEntry> = emptyList()

    fun submitList(newItems: List<AppEntry>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemQuickAppBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.ivQuickAppIcon.setImageDrawable(item.icon)
        holder.binding.tvQuickAppName.text = item.label
        holder.binding.root.setOnClickListener { onLaunch(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemQuickAppBinding) : RecyclerView.ViewHolder(binding.root)
}
