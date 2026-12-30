package si.lukabencina.kilometrina.ui

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import si.lukabencina.kilometrina.data.TripEntity
import si.lukabencina.kilometrina.data.TripKinds
import si.lukabencina.kilometrina.data.routeAddresses

private val slLocale = Locale.forLanguageTag("sl-SI")
private val dateFormatter = DateTimeFormatter.ofPattern("d. M. yyyy", slLocale)
private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", slLocale)
private val shortDayFormatter = DateTimeFormatter.ofPattern("EEE, d. M.", slLocale)
private val todayFormatter = DateTimeFormatter.ofPattern("EEEE, d. LLLL", slLocale)
private val monthFormatter = DateTimeFormatter.ofPattern("LLLL yyyy", slLocale)

fun formatShortDay(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(shortDayFormatter).replaceFirstChar { it.uppercase() }

/** Today in the nominative month form used in dates, e.g. "Torek, 29. december". */
fun formatToday(): String = LocalDate.now().format(todayFormatter).replaceFirstChar { it.uppercase() }

fun formatMonth(month: YearMonth): String = month.atDay(1).format(monthFormatter).replaceFirstChar { it.uppercase() }

fun tripMonth(trip: TripEntity): YearMonth =
    YearMonth.from(Instant.ofEpochMilli(trip.startTime).atZone(ZoneId.systemDefault()))

fun formatDuration(millis: Long): String {
    val minutes = millis.coerceAtLeast(0L) / 60_000L
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

/** Slovenian count forms: 1 vožnja, 2 vožnji, 3 vožnje, 5 voženj, 101 vožnja. */
fun countLabel(count: Int, one: String, two: String, few: String, many: String): String = "$count " + when (count % 100) {
    1 -> one
    2 -> two
    3, 4 -> few
    else -> many
}

fun tripCountLabel(count: Int) = countLabel(count, "vožnja", "vožnji", "vožnje", "voženj")
fun attachmentCountLabel(count: Int) = countLabel(count, "priloga", "prilogi", "priloge", "prilog")
fun expenseCountLabel(count: Int) = countLabel(count, "strošek", "stroška", "stroški", "stroškov")

fun extraPointCountLabel(count: Int) = countLabel(count, "dodatna točka", "dodatni točki", "dodatne točke", "dodatnih točk")

fun formatDate(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(dateFormatter)

fun formatTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(timeFormatter)

fun formatKm(meters: Double, decimals: Int = 1): String =
    String.format(slLocale, "%.${decimals}f km", meters / 1000.0)

fun formatMoney(amount: Double): String = NumberFormat.getCurrencyInstance(slLocale).format(amount)

fun tripCompensation(trip: TripEntity): Double = if (trip.tripKind == TripKinds.PRIVATE) 0.0 else
    BigDecimal.valueOf(trip.distanceMeters).movePointLeft(3).multiply(BigDecimal.valueOf(trip.ratePerKm))
        .setScale(2, RoundingMode.HALF_UP).toDouble()

fun tripAdditionalCosts(trip: TripEntity): Double = if (trip.tripKind == TripKinds.PRIVATE) 0.0 else (trip.tollsCents.toLong() + trip.parkingCents.toLong()) / 100.0

fun sumMoney(amounts: Iterable<Double>): Double = amounts.fold(BigDecimal.ZERO) { sum, amount ->
    sum + BigDecimal.valueOf(amount)
}.setScale(2, RoundingMode.HALF_UP).toDouble()

fun tripTotalCost(trip: TripEntity): Double = sumMoney(listOf(tripCompensation(trip), tripAdditionalCosts(trip)))

fun shortLocation(address: String?): String {
    if (address.isNullOrBlank()) return "Lokacija ni na voljo"
    return address.trim()
}


fun tripDisplayTitle(trip: TripEntity): String =
    trip.description.trim().ifBlank { trip.purpose.trim().ifBlank { "Službena pot" } }

fun formatTripRoute(trip: TripEntity, shorten: Boolean = true): String {
    val addresses = trip.routeAddresses()
    if (addresses.isEmpty()) return "Lokacija ni na voljo"
    val values = if (shorten) addresses.map(::shortLocation) else addresses
    return values.joinToString(" → ")
}
