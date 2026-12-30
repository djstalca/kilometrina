package si.lukabencina.kilometrina

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import si.lukabencina.kilometrina.data.Clinic
import si.lukabencina.kilometrina.data.ClinicRegister

class ClinicRegisterTest {
    private val bundled = ClinicRegister.parse(listOf("src/main/assets", "app/src/main/assets").map { File(it, ClinicRegister.ASSET) }
        .first { it.isFile }.readText())
    private fun register(vararg streets: String, town: String = "Ljubljana", post: String = "1000") =
        ClinicRegister(streets.map { Clinic(it, it, post, town) })
    /** The clinics below have no position, so only the address counts. */
    private fun ClinicRegister.at(label: String) = near(label, 46.05, 14.50)
    private fun ClinicRegister.names(label: String) = at(label).map { it.clinic.name to it.sameAddress }

    @Test fun addressIsMatchedInTheFormsUsedByBothSources() {
        fun same(street: String, label: String) = assertEquals(label, listOf(street to true), register(street).names(label))
        same("Zvezna ulica 2a", "Zvezna ulica 2A, Ljubljana")
        same("Cesta 4. maja 17", "Cesta 4. maja 17, Ljubljana")
        same("C. Notranjskega odreda 9", "Cesta notranjskega odreda 9, 1000 Ljubljana")
        same("Ul. Pohorskega bataljona 11", "Ulica pohorskega bataljona 11, Ljubljana")
        same("Šmartinska cesta 56", "smartinska cesta 56-58, Ljubljana, Slovenija")
        assertEquals(listOf("Trg 4. julija 4" to true, "Trg 4. julija 9" to false),
            register("Trg 4. julija 9", "Trg 4. julija 4", "Trg 4. julija 64").names("Trg 4. julija 4, Ljubljana"))
    }

    @Test fun otherTownStreetOrFarNumberIsNotSuggested() {
        val clinic = register("Partizanska cesta 14")
        assertTrue(clinic.at("Partizanska cesta 14, Maribor").isEmpty())
        assertTrue(clinic.at("Partizanska cesta 14, 2000 Ljubljana").isEmpty())
        assertTrue(clinic.at("Partizanska ulica 14, Ljubljana").isEmpty())
        assertTrue(clinic.at("Partizanska cesta 140, Ljubljana").isEmpty())
        for (label in listOf("", "Ljubljana", "46.05000, 14.50000", "Lokacija ni na voljo")) assertTrue(label, clinic.at(label).isEmpty())
        // The phone may name the municipality instead of the post office.
        val village = ClinicRegister(listOf(Clinic("Dent", "Obala 77", "6320", "Portorož", "Piran")))
        assertEquals(1, village.at("Obala 77, Piran").size)
        assertEquals(1, register("Primožičeva ulica 2", town = "Ljubljana - Črnuče", post = "1231").at("Primožičeva ulica 2, Ljubljana").size)
    }

    @Test fun knownPositionDecidesWhatIsClose() {
        fun clinic(name: String, street: String, lat: Double) = Clinic(name, street, "1000", "Ljubljana", lat = lat, lon = 14.5)
        val register = ClinicRegister(listOf(clinic("Daleč", "Dunajska cesta 154", 46.20), clinic("Blizu", "Linhartova cesta 1", 46.0545),
            clinic("Najbližje", "Vojkova cesta 1", 46.0505), clinic("Pred vrati", "Topniška ulica 9", 46.0520)))
        val here = register.near("Topniška ulica 9, Ljubljana", 46.05, 14.5)
        // The matching address leads, then distance; the same street 15 km away is not offered.
        assertEquals(listOf("Pred vrati", "Najbližje", "Blizu"), here.map { it.clinic.name })
        assertEquals(500.0, requireNotNull(here.last().distance), 5.0)
        assertTrue(register.near("Dunajska cesta 154, Ljubljana", 46.05, 14.5).none { it.clinic.name == "Daleč" })
        // Coordinates are enough when the phone has no address.
        assertEquals("Najbližje", register.near("46.05000, 14.50000", 46.05, 14.5).first().clinic.name)
        assertEquals(listOf("Blizu", "Daleč"), register.search("cesta", 46.0545, 14.5).map { it.name }.filter { it != "Najbližje" })
    }

    @Test fun onlyAnUnmistakableClinicIsFilledIn() {
        fun match(name: String, same: Boolean, distance: Double?) = ClinicRegister.Match(Clinic(name, "Ulica 1", "1000", "Ljubljana"), same, distance)
        fun likely(vararg matches: ClinicRegister.Match) = ClinicRegister.onlyLikely(matches.toList())?.name
        assertEquals("A", likely(match("A", true, 180.0), match("B", false, 20.0)))
        assertEquals("A", likely(match("A", false, 60.0), match("B", false, 140.0)))
        assertEquals(null, likely(match("A", true, 10.0), match("B", true, 10.0)))
        assertEquals(null, likely(match("A", false, 60.0), match("B", false, 90.0)))
        assertEquals(null, likely(match("A", false, 140.0)))
        assertEquals(null, likely(match("A", false, null)))
        assertEquals(null, likely())
    }

    @Test fun searchIgnoresAccentsAndPutsTheClosestFirst() {
        val register = ClinicRegister(listOf(Clinic("Studio Žagar", "Obala 1", "6320", "Portorož", lat = 45.51, lon = 13.59),
            Clinic("Žagar dent", "Glavni trg 1", "2000", "Maribor")))
        assertEquals(listOf("Žagar dent", "Studio Žagar"), register.search("zagar").map { it.name })
        assertEquals(listOf("Studio Žagar", "Žagar dent"), register.search("ŽAGAR", 45.52, 13.60).map { it.name })
        assertEquals(listOf("Žagar dent"), register.search("glavni zag").map { it.name })
        assertTrue(register.search("agar").isEmpty())
        assertTrue(register.search("ža").isEmpty())
        assertEquals("Žagar dent, Maribor", register.search("glavni").single().tripLabel)
    }

    @Test fun bundledListIsCompleteAndFindsEveryClinicAtItsOwnAddress() {
        val clinics = bundled.clinics
        assertTrue("${clinics.size}", clinics.size > 1_200)
        assertTrue(clinics.all { it.name.isNotBlank() && it.name.length <= 60 && it.town.isNotBlank() && Regex("[0-9]{4}").matches(it.post) })
        // A saved place is recognised by its name, so one name must not stand for two addresses.
        assertEquals(clinics.size, clinics.map { it.name.lowercase() to it.address }.distinct().size)
        assertTrue(clinics.groupBy { it.name.lowercase() }.values.all { same -> same.map { it.address }.distinct().size == 1 })
        val lost = clinics.filter { clinic -> bundled.near("${clinic.street.substringBefore(',')}, ${clinic.town}", clinic.lat ?: 0.0, clinic.lon ?: 0.0, 50)
            .none { it.clinic == clinic } }
        assertTrue("${lost.size}: ${lost.take(20)}", lost.size <= 5)
    }

    @Test fun bundledPositionsFitTheirTowns() {
        val located = bundled.clinics.filter { it.lat != null && it.lon != null }
        assertTrue("${located.size}", located.size > 1_250)
        assertTrue(located.all { it.lat!! in 45.4..46.9 && it.lon!! in 13.3..16.7 })
        // A mistaken town would put a clinic far from the others with the same postal code.
        val far = located.groupBy { it.post }.values.flatMap { same ->
            val lat = same.map { it.lat!! }.sorted()[same.size / 2]
            val lon = same.map { it.lon!! }.sorted()[same.size / 2]
            same.filter { it.distanceTo(lat, lon)!! > 15_000 }
        }
        assertTrue("$far", far.isEmpty())
        val savska = located.first { it.street == "Savska cesta 10" }
        assertTrue(savska.distanceTo(46.0643, 14.5259)!! < 20)
    }
}
