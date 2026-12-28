package com.bitcoinai.analyst

import com.bitcoinai.analyst.alerts.AlertEvaluator
import com.bitcoinai.analyst.alerts.AlertSetting
import com.bitcoinai.analyst.alerts.AlertState
import com.bitcoinai.analyst.alerts.AlertType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEvaluatorTest {

    private val base = AlertState(
        price = 50_000.0,
        change24hPct = 1.0,
        rsi = 50.0,
        ema20 = 49_500.0,
        ema50 = 49_000.0,
        macdHistogram = 10.0,
        volumeRatio = 1.0,
        atrPct = 1.5,
        bias = "NEUTRAL",
    )

    private fun allSettings(enabled: Boolean = true, threshold: Double? = null): List<AlertSetting> =
        AlertType.entries.map { AlertSetting(it, enabled, threshold ?: it.defaultThreshold, 0L) }

    private fun settingsFor(type: AlertType, enabled: Boolean = true, threshold: Double = type.defaultThreshold, last: Long = 0L) =
        AlertType.entries.map { AlertSetting(it, it == type && enabled, if (it == type) threshold else it.defaultThreshold, if (it == type) last else 0L) }

    @Test fun nothingFiresWithoutAPreviousSnapshot() {
        val cur = base.copy(rsi = 80.0, bias = "BULLISH")
        assertTrue(AlertEvaluator.evaluate(null, cur, allSettings(), 10_000_000L).isEmpty())
    }

    @Test fun nothingFiresWhenAllAlertsAreDisabled() {
        val prev = base
        val cur = base.copy(rsi = 80.0, bias = "BULLISH", change24hPct = 9.0)
        assertTrue(AlertEvaluator.evaluate(prev, cur, allSettings(enabled = false), 10_000_000L).isEmpty())
    }

    @Test fun rsiOverboughtCrossFiresOnlyOnCrossing() {
        val settings = settingsFor(AlertType.RSI, threshold = 70.0)
        val cross = base.copy(rsi = 72.0)
        val events = AlertEvaluator.evaluate(base.copy(rsi = 68.0), cross, settings, 1_000_000L)
        assertEquals(1, events.size)
        assertEquals(AlertType.RSI, events[0].type)
        assertTrue(events[0].title.contains("overbought", ignoreCase = true))
        assertTrue(events[0].message.contains("72.0"))
        // Already above the threshold: no repeated alert.
        val again = AlertEvaluator.evaluate(base.copy(rsi = 72.0), base.copy(rsi = 78.0), settings, 20_000_000L)
        assertTrue(again.none { it.type == AlertType.RSI })
        // Exact threshold counts as crossing.
        val exact = AlertEvaluator.evaluate(base.copy(rsi = 69.9), base.copy(rsi = 70.0), settings, 1_000_000L)
        assertEquals(1, exact.count { it.type == AlertType.RSI })
    }

    @Test fun rsiOversoldCrossUsesMirroredThreshold() {
        val settings = settingsFor(AlertType.RSI, threshold = 70.0)
        val events = AlertEvaluator.evaluate(base.copy(rsi = 32.0), base.copy(rsi = 29.9), settings, 1_000_000L)
        assertEquals(1, events.size)
        assertTrue(events[0].title.contains("oversold", ignoreCase = true))
        assertTrue(events[0].message.contains("29.9"))
    }

    @Test fun cooldownSuppressesRepeatedAlertsOfSameType() {
        val settings = settingsFor(AlertType.RSI, threshold = 70.0, last = 1_000_000L)
        val now = 1_000_000L + 60_000L // 1 minute later, cooldown is 3 hours
        val events = AlertEvaluator.evaluate(base.copy(rsi = 68.0), base.copy(rsi = 72.0), settings, now)
        assertTrue(events.none { it.type == AlertType.RSI })
        val afterCooldown = now + AlertType.RSI.cooldownMs
        val later = AlertEvaluator.evaluate(base.copy(rsi = 68.0), base.copy(rsi = 72.0), settings, afterCooldown)
        assertEquals(1, later.count { it.type == AlertType.RSI })
    }

    @Test fun priceChangeCrossFiresUpAndDown() {
        val settings = settingsFor(AlertType.PRICE_CHANGE, threshold = 5.0)
        val up = AlertEvaluator.evaluate(base.copy(change24hPct = 3.0), base.copy(change24hPct = 5.2), settings, 1_000_000L)
        assertEquals(1, up.size)
        assertEquals(AlertType.PRICE_CHANGE, up[0].type)
        assertTrue(up[0].message.contains("5.20%"))
        val down = AlertEvaluator.evaluate(base.copy(change24hPct = -4.0), base.copy(change24hPct = -6.5), settings, 1_000_000L)
        assertEquals(1, down.size)
        assertTrue(down[0].message.contains("down"))
        // Still above threshold: no new event.
        val still = AlertEvaluator.evaluate(base.copy(change24hPct = 6.0), base.copy(change24hPct = 7.5), settings, 1_000_000L)
        assertTrue(still.isEmpty())
        // Missing change data: skipped safely.
        val missing = AlertEvaluator.evaluate(base.copy(change24hPct = null), base.copy(change24hPct = 9.0), settings, 1_000_000L)
        assertTrue(missing.isEmpty())
    }

    @Test fun emaCrossFiresOnGoldenAndDeathCross() {
        val settings = settingsFor(AlertType.EMA_CROSS)
        val golden = AlertEvaluator.evaluate(base.copy(ema20 = 48_900.0, ema50 = 49_000.0), base.copy(ema20 = 49_100.0, ema50 = 49_000.0), settings, 1_000_000L)
        assertEquals(1, golden.size)
        assertTrue(golden[0].title.contains("above", ignoreCase = true))
        val death = AlertEvaluator.evaluate(base.copy(ema20 = 49_100.0, ema50 = 49_000.0), base.copy(ema20 = 48_900.0, ema50 = 49_000.0), settings, 1_000_000L)
        assertEquals(1, death.size)
        assertTrue(death[0].title.contains("below", ignoreCase = true))
        // No cross: stays silent.
        val none = AlertEvaluator.evaluate(base.copy(ema20 = 49_100.0), base.copy(ema20 = 49_200.0), settings, 1_000_000L)
        assertTrue(none.isEmpty())
    }

    @Test fun macdHistogramFlipFires() {
        val settings = settingsFor(AlertType.MACD_CROSS)
        val pos = AlertEvaluator.evaluate(base.copy(macdHistogram = -2.0), base.copy(macdHistogram = 1.0), settings, 1_000_000L)
        assertEquals(1, pos.size)
        assertTrue(pos[0].title.contains("positive", ignoreCase = true))
        val neg = AlertEvaluator.evaluate(base.copy(macdHistogram = 2.0), base.copy(macdHistogram = -1.0), settings, 1_000_000L)
        assertEquals(1, neg.size)
        assertTrue(neg[0].title.contains("negative", ignoreCase = true))
        // NaN is handled safely.
        val nan = AlertEvaluator.evaluate(base.copy(macdHistogram = Double.NaN), base.copy(macdHistogram = 1.0), settings, 1_000_000L)
        assertTrue(nan.isEmpty())
    }

    @Test fun volumeAndVolatilitySpikesFireOnCrossing() {
        val volume = settingsFor(AlertType.VOLUME_SPIKE, threshold = 2.0)
        val vEvents = AlertEvaluator.evaluate(base.copy(volumeRatio = 1.5), base.copy(volumeRatio = 2.4), volume, 1_000_000L)
        assertEquals(1, vEvents.size)
        assertEquals(AlertType.VOLUME_SPIKE, vEvents[0].type)
        assertTrue(vEvents[0].message.contains("2.40x"))

        val vol = settingsFor(AlertType.VOLATILITY_SPIKE, threshold = 4.0)
        val aEvents = AlertEvaluator.evaluate(base.copy(atrPct = 3.0), base.copy(atrPct = 4.5), vol, 1_000_000L)
        assertEquals(1, aEvents.size)
        assertEquals(AlertType.VOLATILITY_SPIKE, aEvents[0].type)
        assertTrue(aEvents[0].message.contains("4.50%"))
    }

    @Test fun assessmentChangeFiresWhenBiasChanges() {
        val settings = settingsFor(AlertType.ASSESSMENT_CHANGE)
        val events = AlertEvaluator.evaluate(base.copy(bias = "NEUTRAL"), base.copy(bias = "BULLISH"), settings, 1_000_000L)
        assertEquals(1, events.size)
        assertTrue(events[0].message.contains("neutral"))
        assertTrue(events[0].message.contains("bullish"))
        assertTrue(AlertEvaluator.evaluate(base.copy(bias = "BULLISH"), base.copy(bias = "BULLISH"), settings, 1_000_000L).isEmpty())
    }

    @Test fun multipleAlertsCanFireInOneCheck() {
        val cur = base.copy(change24hPct = 8.0, rsi = 75.0, volumeRatio = 3.0, bias = "BULLISH")
        val events = AlertEvaluator.evaluate(base, cur, allSettings(), 1_000_000L)
        val types = events.map { it.type }.toSet()
        assertTrue(AlertType.PRICE_CHANGE in types)
        assertTrue(AlertType.RSI in types)
        assertTrue(AlertType.VOLUME_SPIKE in types)
        assertTrue(AlertType.ASSESSMENT_CHANGE in types)
    }

    @Test fun thresholdsAreClampedToValidRange() {
        val settings = settingsFor(AlertType.RSI, threshold = 150.0) // clamped to 90
        val events = AlertEvaluator.evaluate(base.copy(rsi = 88.0), base.copy(rsi = 91.0), settings, 1_000_000L)
        assertEquals(1, events.size)
    }

    @Test fun alertStateJsonRoundTrip() {
        val json = base.copy(change24hPct = -3.25).toJson()
        val back = AlertState.fromJson(json)
        assertNotNull(back)
        back!!
        assertEquals(base.price, back.price, 0.0)
        assertEquals(-3.25, back.change24hPct!!, 0.0)
        assertEquals(base.rsi, back.rsi, 0.0)
        assertEquals(base.bias, back.bias)
        val noChange = AlertState.fromJson(base.copy(change24hPct = null).toJson())!!
        assertNull(noChange.change24hPct)
        assertNull(AlertState.fromJson("not json"))
        assertNull(AlertState.fromJson("{}"))
    }
}
