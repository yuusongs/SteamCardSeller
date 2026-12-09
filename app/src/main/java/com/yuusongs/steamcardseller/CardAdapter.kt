package com.yuusongs.steamcardseller

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class CardAdapter(
    val items: MutableList<CardItem>,
    val onItemClick: (CardItem) -> Unit = {},
    val onSelectionChanged: () -> Unit = {},
    val modeProvider: (CardItem) -> Int = { 0 }
) : RecyclerView.Adapter<CardAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val check: CheckBox = v.findViewById(R.id.check)
        val icon: ImageView = v.findViewById(R.id.icon)
        val name: TextView = v.findViewById(R.id.name)
        val game: TextView = v.findViewById(R.id.game)
        val price: TextView = v.findViewById(R.id.price)
        val receive: TextView = v.findViewById(R.id.receive)
        val foilBadge: TextView = v.findViewById(R.id.foilBadge)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_card, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.check.setOnCheckedChangeListener(null)
        holder.check.isChecked = item.selected
        holder.check.setOnCheckedChangeListener { _, checked ->
            item.selected = checked
            onSelectionChanged()
        }
        holder.name.text = if (item.amount > 1) "${item.name}  ×${item.amount}" else item.name
        holder.game.text = item.gameName
        holder.foilBadge.visibility = if (item.isFoil) View.VISIBLE else View.GONE
        holder.price.text = when {
            item.lowestCents < 0 -> "价格获取中…"
            else -> {
                val vol = if (item.volume24h >= 0) " · 24h ${item.volume24h} 件" else ""
                "最低 ¥%.2f  中位 ¥%.2f%s".format(
                    item.lowestCents / 100.0,
                    item.medianCents / 100.0,
                    vol
                )
            }
        }

        val mode = modeProvider(item)
        when {
            item.lowestCents < 0 -> {
                holder.receive.visibility = View.GONE
            }
            mode < 0 -> {
                holder.receive.visibility = View.VISIBLE
                holder.receive.setTextColor(0xFFEF6461.toInt())
                holder.receive.text = "已设置：闪卡暂不出售"
            }
            else -> {
                holder.receive.visibility = View.VISIBLE
                holder.receive.setTextColor(0xFF7ED957.toInt())
                val count = if (item.amount > 1) "  ×${item.amount}" else ""
                val prefix = if (item.customBuyerCents != null) "自定义 · " else ""
                // 口径与 Steam 一致：买家支付多少（Steam 挂单页显示的那个数），
                // 以及扣掉手续费后卖家实收多少。
                val receive = effectiveReceiveCents(item, mode)
                holder.receive.text = "${prefix}买家付 ¥%.2f   →   实收 ¥%.2f%s".format(
                    buyerPaysCents(receive.toInt()) / 100.0,
                    receive / 100.0,
                    count
                )
            }
        }

        holder.icon.load(item.iconUrl) {
            crossfade(true)
            placeholder(android.R.color.transparent)
            error(android.R.color.transparent)
        }
        holder.itemView.setOnClickListener { onItemClick(item) }
    }

    override fun getItemCount(): Int = items.size
}
