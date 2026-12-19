package com.thirks.iptv

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Compact TV dimensions without changing Android display density or mobile layouts.
 * Honor the user's existing TV density preference. Keep text styles under the app theme.
 */
internal fun sportsDp(tv:Boolean, standard:Int, compact:Int):Dp =
    if(tv) (compact * Theme.tvScale).dp else standard.dp
