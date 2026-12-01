package com.cardtrack.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.House
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardtrack.data.CardEntity
import com.cardtrack.domain.Category

private val LightColors = lightColorScheme(
    primary = Color(0xFF5B5BF7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7E7FF),
    onPrimaryContainer = Color(0xFF1C1C6B),
    secondary = Color(0xFF14B8A6),
    onSecondary = Color.White,
    background = Color(0xFFF4F5FA),
    onBackground = Color(0xFF12131A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF12131A),
    surfaceVariant = Color(0xFFEEF0F6),
    onSurfaceVariant = Color(0xFF6B7080),
    outline = Color(0xFFD5D8E2),
    outlineVariant = Color(0xFFE8EAF1),
    error = Color(0xFFE5484D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF7F8FC),
    surfaceContainerHighest = Color(0xFFEEF0F6),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8B8BFF),
    onPrimary = Color(0xFF14143D),
    primaryContainer = Color(0xFF2A2A5C),
    onPrimaryContainer = Color(0xFFE0E0FF),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF003731),
    background = Color(0xFF0D0F14),
    onBackground = Color(0xFFECEEF5),
    surface = Color(0xFF161922),
    onSurface = Color(0xFFECEEF5),
    surfaceVariant = Color(0xFF222634),
    onSurfaceVariant = Color(0xFF9AA0B4),
    outline = Color(0xFF3A3F50),
    outlineVariant = Color(0xFF262A37),
    error = Color(0xFFFF6B6F),
    surfaceContainerLowest = Color(0xFF0D0F14),
    surfaceContainerLow = Color(0xFF161922),
    surfaceContainer = Color(0xFF161922),
    surfaceContainerHigh = Color(0xFF1C2029),
    surfaceContainerHighest = Color(0xFF262A37),
)

object AppColors {
    val Success = Color(0xFF16A34A)
    val Warning = Color(0xFFF59E0B)
    val Danger = Color(0xFFE5484D)
    val HeroStart = Color(0xFF1E2140)
    val HeroEnd = Color(0xFF3A3F94)
    val OnHeroGood = Color(0xFF5EEAD4)
    val OnHeroWarn = Color(0xFFFCD34D)
    /** Light red that stays readable on the dark dashboard card. */
    val OnHeroBill = Color(0xFFFCA5A5)
    val OnHeroDanger = Color(0xFFFF8A8E)
}

/** Green below 75%, amber up to 100%, red above. */
fun levelColor(fraction: Float, onDark: Boolean = false): Color = when {
    fraction >= 1f -> if (onDark) AppColors.OnHeroDanger else AppColors.Danger
    fraction >= 0.75f -> if (onDark) AppColors.OnHeroWarn else AppColors.Warning
    else -> if (onDark) AppColors.OnHeroGood else AppColors.Success
}

val Category.color: Color
    get() = when (this) {
        Category.FOOD -> Color(0xFFF97316)
        Category.GROCERIES -> Color(0xFF22C55E)
        Category.SHOPPING -> Color(0xFF8B5CF6)
        Category.TRAVEL -> Color(0xFF0EA5E9)
        Category.FUEL -> Color(0xFFEF4444)
        Category.BILLS -> Color(0xFFEAB308)
        Category.RENT -> Color(0xFF2563EB)
        Category.ENTERTAINMENT -> Color(0xFFEC4899)
        Category.HEALTH -> Color(0xFF14B8A6)
        Category.EDUCATION -> Color(0xFF6366F1)
        Category.EMI -> Color(0xFFB45309)
        Category.TRANSFERS -> Color(0xFF0EA5E9)
        Category.OTHERS -> Color(0xFF94A3B8)
    }

val Category.icon: ImageVector
    get() = when (this) {
        Category.FOOD -> Icons.Rounded.Restaurant
        Category.GROCERIES -> Icons.Rounded.ShoppingCart
        Category.SHOPPING -> Icons.Rounded.ShoppingBag
        Category.TRAVEL -> Icons.Rounded.Flight
        Category.FUEL -> Icons.Rounded.LocalGasStation
        Category.BILLS -> Icons.Rounded.Receipt
        Category.RENT -> Icons.Rounded.House
        Category.ENTERTAINMENT -> Icons.Rounded.Movie
        Category.HEALTH -> Icons.Rounded.MedicalServices
        Category.EDUCATION -> Icons.Rounded.School
        Category.EMI -> Icons.Rounded.AccountBalance
        Category.TRANSFERS -> Icons.Rounded.People
        Category.OTHERS -> Icons.Rounded.MoreHoriz
    }

private val CardGradients = listOf(
    listOf(Color(0xFF1E293B), Color(0xFF475569)),
    listOf(Color(0xFF4338CA), Color(0xFF7C3AED)),
    listOf(Color(0xFF0F766E), Color(0xFF0284C7)),
    listOf(Color(0xFF9F1239), Color(0xFFEA580C)),
    listOf(Color(0xFF111827), Color(0xFF374151)),
    listOf(Color(0xFF166534), Color(0xFF15803D)),
)

fun cardBrush(index: Int): Brush = Brush.linearGradient(CardGradients[index.mod(CardGradients.size)])
fun cardSwatch(index: Int): Color = CardGradients[index.mod(CardGradients.size)][1]

private val CreditGradient = listOf(Color(0xFF7F1D1D), Color(0xFFDC2626))
private val BankGradient = listOf(Color(0xFF14532D), Color(0xFF16A34A))
private fun CardEntity.isCreditCard() = isCredit && !isAccount

/** Credit cards are red; debit cards and bank accounts (UPI) are green. */
fun cardBrush(card: CardEntity): Brush = Brush.linearGradient(if (card.isCreditCard()) CreditGradient else BankGradient)
fun cardSwatch(card: CardEntity): Color = (if (card.isCreditCard()) CreditGradient else BankGradient)[1]
val heroBrush: Brush = Brush.linearGradient(listOf(AppColors.HeroStart, AppColors.HeroEnd))

private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun CardTrackTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
