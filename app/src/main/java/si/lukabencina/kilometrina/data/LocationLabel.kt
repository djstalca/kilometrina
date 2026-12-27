package si.lukabencina.kilometrina.data

/** Formats newly resolved addresses only; never rewrites historical trip text. */
fun preciseLocationLabel(
    street: String?,
    houseNumber: String?,
    city: String?,
    district: String? = null,
    addressLine: String? = null,
    countryCode: String? = null,
    countryName: String? = null,
): String? {
    fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }
    val road = street.clean()
    val number = houseNumber.clean() ?: road?.let { name ->
        // Only use a number directly adjoining the same street, never the postal code after a comma.
        val streetPart = addressLine.clean()?.split(',')?.map { it.trim() }?.firstOrNull {
            it.startsWith("$name ", true) || it.endsWith(" $name", true)
        }
        streetPart?.let {
            val suffix = if (it.startsWith("$name ", true)) it.drop(name.length) else it.dropLast(name.length)
            // Village streets often share the town name: "Rakek, 1381 Rakek" has no house number.
            val postalCode = !it.startsWith("$name ", true) && Regex("""[0-9]{4,}""").matches(suffix.trim())
            suffix.trim().takeIf { value -> !postalCode &&
                Regex("""[0-9]{1,4}(?:[ -]?[\p{L}]|[-/][0-9]{1,4}[\p{L}]?)?""").matches(value) }
        }
    }
    val town = city.clean() ?: district.clean()
    val streetAddress = road?.let {
        if (number != null && !it.equals(number, true) && !it.endsWith(" $number", true)) "$it $number" else it
    }
    // Providers occasionally supply a full line but omit the separate street fields.
    if (streetAddress == null) return addressLine.clean()?.takeUnless {
        it.equals(countryName.clean(), ignoreCase = true)
    } ?: town
    val parts = listOfNotNull(streetAddress, town,
        countryName.clean()?.takeIf { !countryCode.isNullOrBlank() && !countryCode.equals("SI", true) })
    return parts.distinct().joinToString(", ")
}
