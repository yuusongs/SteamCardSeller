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
    val modeProvider: (CardItem) -> Int = { 0 },
    /** 单张重查价格。价格获取失败多是网络抖动或限流，逐张重试比整页刷新更省事。 */
    val onRetryPrice: (CardItem) -> Unit = {}
) : RecyclerView.Adapter<CardAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val check: CheckBox = v.findViewById(R.id.check)
        val icon: ImageView = v.findViewById(R.id.icon)
        val name: TextView = v.findViewById(R.id.name)
        val game: TextView = v.findViewById(R.id.game)
        val price: TextView = v.findViewById(R.id.price)
        val receive: TextView = v.findViewById(R.id.receive)
        val foilBadge: TextView = v.findViewById(R.id.foilBadge)
        val sellState: TextView = v.findViewById(R.id.sellState)
        val retryPrice: TextView = v.findViewById(R.id.retryPrice)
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

        // 上架状态标识：待确认显示黄点，失败显示红字；未处理的卡不显示，
        // 避免刚掉落的新卡被误认为处理过。
        when (item.sellState) {
            SellState.PENDING -> {
                holder.sellState.visibility = View.VISIBLE
                holder.sellState.text = "● 待确认"
                holder.sellState.setTextColor(0xFFF0BE59.toInt())
                holder.sellState.setBackgroundResource(R.drawable.bg_badge_pending)
            }
            SellState.FAILED -> {
                holder.sellState.visibility = View.VISIBLE
                holder.sellState.text = "失败"
                holder.sellState.setTextColor(0xFFEF6461.toInt())
                holder.sellState.setBackgroundResource(R.drawable.bg_badge_failed)
            }
            SellState.NONE -> {
                holder.sellState.visibility = View.GONE
            }
        }
        holder.price.text = when {
            item.lowestCents < 0 && item.priceError.isNotBlank() ->
                "价格获取失败 · ${item.priceError}"
            item.lowestCents < 0 -> "正在获取价格…"
            else -> {
                val vol = if (item.volume24h >= 0) " · 24h ${item.volume24h} 件" else ""
                "最低 ¥%.2f  中位 ¥%.2f%s".format(
                    item.lowestCents / 100.0,
                    item.medianCents / 100.0,
                    vol
                )
            }
        }

        // 只有「查过且失败」才给重查入口；未开始查询时不需要
        if (item.lowestCents < 0 && item.priceError.isNotBlank()) {
            holder.retryPrice.visibility = View.VISIBLE
            holder.retryPrice.setOnClickListener { onRetryPrice(item) }
        } else {
            holder.retryPrice.visibility = View.GONE
            holder.retryPrice.setOnClickListener(null)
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
