package de.oscarhbrs.tankpreise

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import org.osmdroid.util.GeoPoint

class StationAdapter(
    private val fuel: Fuel,
    private val isFavorite: (String) -> Boolean,
    private val onClick: (Station) -> Unit
) : RecyclerView.Adapter<StationAdapter.Holder>() {

    private var items: List<Station> = emptyList()
    private var origin: GeoPoint? = null
    private var min = 0.0
    private var max = 0.0

    fun submit(list: List<Station>, origin: GeoPoint?) {
        items = list
        this.origin = origin
        val prices = list.filter { it.isOpen }.mapNotNull { it.price(fuel) }
        min = prices.minOrNull() ?: 0.0
        max = prices.maxOrNull() ?: 0.0
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val price: TextView = view.findViewById(R.id.item_price)
        val title: TextView = view.findViewById(R.id.item_title)
        val subtitle: TextView = view.findViewById(R.id.item_subtitle)
        val star: ImageView = view.findViewById(R.id.item_star)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_station, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val s = items[position]
        val p = s.price(fuel)
        val bg = if (p == null || !s.isOpen) PriceColors.GREY else PriceColors.color(p, min, max)
        holder.price.text = Format.price(p)
        holder.price.backgroundTintList = ColorStateList.valueOf(bg)
        holder.price.setTextColor(PriceColors.textColorFor(bg))
        holder.title.text = s.title

        val distance = origin?.let { Format.distance(it.distanceToAsDouble(GeoPoint(s.lat, s.lng))) }
        holder.subtitle.text = listOfNotNull(
            s.address.ifBlank { null },
            distance,
            if (s.isOpen) null else "geschlossen"
        ).joinToString(" · ")

        holder.star.isVisible = isFavorite(s.id)
        holder.star.imageTintList = ColorStateList.valueOf(PriceColors.GOLD)
        holder.itemView.setOnClickListener { onClick(s) }
    }
}
