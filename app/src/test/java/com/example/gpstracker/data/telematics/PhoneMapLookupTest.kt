package com.example.gpstracker.data.telematics

import com.example.gpstracker.domain.map.MapLookup
import com.example.gpstracker.model.map.RoadInfo
import com.example.gpstracker.ui.model.CarSource
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneMapLookupTest {
    /** About 1 metre north in degrees of latitude. */
    private val metre = 1 / 111_195.0

    private val asked = mutableListOf<Double>()

    private fun TestScope.cache(answer: (Double) -> String? = { "Street at ${((it - 54.9) / metre).roundToInt()}" }) =
        PlaceCache(
            namer = { latitude, _ ->
                asked += latitude
                answer(latitude)
            },
            scope = this,
        )

    @Test
    fun `a looked-up name is known nearby, but not far away`() = runTest {
        val places = cache { "Savanorių pr." }
        places.prefetch(54.9, 23.9)
        advanceUntilIdle()

        assertEquals("Savanorių pr.", places.nameNear(54.9 + 100 * metre, 23.9))
        assertNull(places.nameNear(54.9 + 1_000 * metre, 23.9))
    }

    @Test
    fun `asks again only after moving on`() = runTest {
        val places = cache()
        places.prefetch(54.9, 23.9)
        advanceUntilIdle()
        places.prefetch(54.9 + 50 * metre, 23.9)
        advanceUntilIdle()
        assertEquals(1, asked.size)

        places.prefetch(54.9 + 300 * metre, 23.9)
        advanceUntilIdle()
        assertEquals(2, asked.size)
        // the closest known place wins
        assertEquals("Street at 300", places.nameNear(54.9 + 280 * metre, 23.9))
    }

    @Test
    fun `asks once at a time`() = runTest {
        val places = cache()
        places.prefetch(54.9, 23.9)
        places.prefetch(54.9 + 1_000 * metre, 23.9) // the first answer is not back yet
        advanceUntilIdle()
        assertEquals(1, asked.size)
    }

    @Test
    fun `a place without a name or a failed lookup is skipped`() = runTest {
        val places = cache { error("no network") }
        places.prefetch(54.9, 23.9)
        advanceUntilIdle()
        assertNull(places.nameNear(54.9, 23.9))

        // and the next position is asked again
        places.prefetch(54.9 + 500 * metre, 23.9)
        advanceUntilIdle()
        assertEquals(2, asked.size)
    }

    @Test
    fun `the phone knows no speed limits, and the map follows the chosen source`() = runTest {
        val places = cache { "Phone street" }
        places.prefetch(54.9, 23.9)
        advanceUntilIdle()
        val demo = object : MapLookup {
            override fun roadAt(latitude: Double, longitude: Double) = RoadInfo("Demo road", 50)

            override fun placeName(latitude: Double, longitude: Double) = "Demo place"
        }
        var source = CarSource.DemoCar
        val map = SourceMapLookup({ source }, demo, PhoneMapLookup(places))

        assertEquals(50, map.roadAt(54.9, 23.9)?.speedLimitKmh)
        assertEquals("Demo place", map.placeName(54.9, 23.9))

        source = CarSource.Phone
        assertNull(map.roadAt(54.9, 23.9))
        assertEquals("Phone street", map.placeName(54.9, 23.9))
    }
}
