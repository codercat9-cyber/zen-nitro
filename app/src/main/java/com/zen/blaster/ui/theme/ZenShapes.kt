package com.zen.blaster.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

// Material требует CornerBasedShape даже для прямоугольных поверхностей.
val ZenSquare = CutCornerShape(0.dp)
val ZenShapes = Shapes(
    extraSmall = ZenSquare,
    small = ZenSquare,
    medium = ZenSquare,
    large = ZenSquare,
    extraLarge = ZenSquare,
)
val ZenSheetShape = ZenSquare
val ZenCardShape = ZenSquare
