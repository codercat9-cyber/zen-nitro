package com.zen.blaster.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

// Официальная шкала скруглений Material 3 / M3 Expressive.
val ZenShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val ZenSheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
val ZenPillShape = CircleShape
val ZenCardShape = RoundedCornerShape(16.dp)
