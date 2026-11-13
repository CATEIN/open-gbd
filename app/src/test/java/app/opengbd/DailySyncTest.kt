package app.opengbd

import app.opengbd.watch.DailySync
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class DailySyncTest {
    private val now = LocalDateTime.of(2026, 11, 8, 10, 30)

    @Test
    fun laterToday() = assertEquals(LocalDateTime.of(2026, 11, 8, 22, 0), DailySync.nextRun(22 * 60, now))

    @Test
    fun earlierTodayMeansTomorrow() = assertEquals(LocalDateTime.of(2026, 11, 9, 3, 0), DailySync.nextRun(180, now))

    @Test
    fun exactlyNowMeansTomorrow() = assertEquals(LocalDateTime.of(2026, 11, 9, 10, 30), DailySync.nextRun(630, now))
}
