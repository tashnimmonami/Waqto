package com.tashnimmonami.waqto.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AppCatalog
import com.tashnimmonami.waqto.databinding.RowUsageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class UsageItem(val key: String, val pkg: String, val name: String, val subtitle: String, val value: String)

class UsageAdapter(
    private val catalog: AppCatalog,
    private val scope: CoroutineScope,
    private val select: (UsageItem) -> Unit,
) : ListAdapter<UsageItem, UsageAdapter.Holder>(object : DiffUtil.ItemCallback<UsageItem>() {
    override fun areItemsTheSame(oldItem: UsageItem, newItem: UsageItem) = oldItem.key == newItem.key
    override fun areContentsTheSame(oldItem: UsageItem, newItem: UsageItem) = oldItem == newItem
}) {
    inner class Holder(val views: RowUsageBinding) : RecyclerView.ViewHolder(views.root) {
        var job: Job? = null
        private var pkg: String? = null

        fun bind(item: UsageItem) {
            views.name.text = item.name
            views.subtitle.text = item.subtitle
            views.subtitle.isVisible = item.subtitle.isNotEmpty()
            views.value.text = item.value
            views.root.setOnClickListener { select(item) }
            if (pkg == item.pkg) return
            job?.cancel()
            pkg = item.pkg
            val icon = views.icon
            icon.setImageResource(R.drawable.ic_apps)
            icon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(icon.context, R.color.muted))
            job = scope.launch {
                catalog.icon(item.pkg)?.let {
                    icon.imageTintList = null
                    icon.setImageBitmap(it)
                }
            }
        }

        fun release() {
            job?.cancel()
            pkg = null
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(RowUsageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))
    override fun onViewRecycled(holder: Holder) = holder.release()
}
