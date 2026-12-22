package com.nightread.app.ui.theme

import androidx.compose.ui.graphics.Color

// Legacy compatibility aliases mapped to unified NightRead midnight/gold/silver palette
val Purple80 = Color(0xFFE5C07B)
val PurpleGrey80 = Color(0xFFB0BEC5)
val Pink80 = Color(0xFF94A3B8)

val Purple40 = Color(0xFFCFA65F)
val PurpleGrey40 = Color(0xFF64748B)
val Pink40 = Color(0xFF475569)

// Cosmic Midnight & Gold Glass Palette
val BgMainDark = Color(0xFF0F1523)
val BgCardDark = Color(0xFF192236)
val BgPanelDark = Color(0xFF141D30)
val TextPrimaryDark = Color(0xFFF1F5F9)
val TextSecondaryDark = Color(0xFF94A3B8)
val AccentDark = Color(0xFFE5C07B)
val AccentHoverDark = Color(0xFFCFA65F)
val DividerDark = Color(0xFF1E293B)
val SilverHighlight = Color(0xFFE2E8F0)
val SilverBorder = Color(0xFFB0BEC5).copy(alpha = 0.45f)
val SilverGlow = Color(0xFF94A3B8).copy(alpha = 0.25f)
val GlassStroke = Color(0x2EFFFFFF)

// Light / fallback equivalents
val BgMainLight = BgMainDark
val BgCardLight = BgCardDark
val BgPanelLight = BgPanelDark
val TextPrimaryLight = TextPrimaryDark
val TextSecondaryLight = TextSecondaryDark
val AccentLight = AccentDark
val AccentHoverLight = AccentHoverDark
val DividerLight = DividerDark
