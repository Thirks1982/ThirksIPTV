package com.thirks.iptv

import kotlin.math.roundToInt

/** Physical pixels so rounding nine independently measured cards cannot clip the last outline. */
internal data class HubGeometry(val columns:Int,val card:Int,val hero:Int,val shelf:Int)

internal fun hubGeometry(width:Int,height:Int,density:Float,heading:Int,scale:Float):HubGeometry {
    fun px(dp:Int)=(density*dp).roundToInt()
    val gap=px(5)
    val inset=2*px(3)
    val between=px(9)
    val padding=2*px(4)
    val columns=(9f/scale).roundToInt().coerceIn(6,12)
    val card=((width-gap*(columns-1))/columns).coerceAtLeast(inset+1)
    val needed=heading+padding+inset+((card-inset)*1.5f).roundToInt()
    // A larger accessibility size can require a single complete shelf.
    val hero=(height-between-2*needed).coerceIn(px(126),px(182))
    return HubGeometry(columns,card,hero,maxOf(needed,(height-hero-between)/2))
}

internal fun hubAnchor(first:Int,focused:Int,capacity:Int):Int =
    first.coerceIn((focused-capacity+1).coerceAtLeast(0),focused)
