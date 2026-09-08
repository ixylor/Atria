package `in`.binkgo.vdrive.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Radius is used to say how big something is, not to make everything look soft.
 *
 * The mark's own corner is generous (28% of its edge), so panels the size of a
 * card can be round without disagreeing with it. Small controls cannot: the
 * same radius on a chip reads as a pill and loses its edges. The photo tiles
 * deliberately sit outside this scale altogether at 3dp — a photograph is not a
 * card, and rounding it is a decoration applied to someone's memory.
 */
internal val VDriveShapes =
    Shapes(
        extraSmall = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(10.dp),
        medium = RoundedCornerShape(14.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
