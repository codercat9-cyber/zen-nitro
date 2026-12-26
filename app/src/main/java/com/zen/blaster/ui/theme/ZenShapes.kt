package com.zen.blaster.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val ZenControlShape = RoundedCornerShape(6.dp)
val ZenCardShape = RoundedCornerShape(10.dp)
val ZenSheetShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
val ZenShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = ZenControlShape,
    medium = RoundedCornerShape(8.dp),
    large = ZenCardShape,
    extraLarge = RoundedCornerShape(12.dp),
)
