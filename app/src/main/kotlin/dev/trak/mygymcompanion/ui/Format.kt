package dev.trak.mygymcompanion.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.trak.mygymcompanion.R
import dev.trak.mygymcompanion.core.roundKg
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** A load as the user reads and types it: no trailing zeros, French decimal comma (62.5 -> "62,5"). */
fun formatKg(value: Double): String =
    BigDecimal.valueOf(roundKg(value)).stripTrailingZeros().toPlainString().replace('.', ',')

/** "62,5 kg" */
@Composable
fun kgText(value: Double): String = stringResource(R.string.weight_kg, formatKg(value))

// Up to 4 digits and 2 decimals, with a comma or a dot. No sign, no exponent.
private val DECIMAL = Regex("""\d{1,4}([.,]\d{0,2})?""")

/** Whether [text] may stay in a decimal field while the user is typing. */
fun isDecimalInput(text: String): Boolean = text.isEmpty() || DECIMAL.matches(text)

/** Whether [text] may stay in a whole-number field while the user is typing. */
fun isIntInput(text: String): Boolean = text.length <= 3 && text.all { it in '0'..'9' }

/** The number typed in a decimal field, or null if it is empty or incomplete. */
fun parseKg(text: String): Double? =
    if (DECIMAL.matches(text)) text.replace(',', '.').toDoubleOrNull() else null

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)
private val DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRENCH)

/** Short French date of a log ("7 déc."), with the year once it could be ambiguous. */
fun formatLogDate(isoDate: String, today: LocalDate): String {
    val date = try {
        LocalDate.parse(isoDate)
    } catch (_: DateTimeParseException) {
        return isoDate
    }
    return date.format(if (date.isAfter(today.minusMonths(11))) DAY_MONTH else DAY_MONTH_YEAR)
}
