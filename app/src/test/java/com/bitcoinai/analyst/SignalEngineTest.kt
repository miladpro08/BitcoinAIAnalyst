package com.bitcoinai.analyst
import org.junit.Assert.assertTrue
import org.junit.Test
class SignalEngineTest {
 @Test fun flatSeriesProducesFiniteIndicators() {
  val candles = (0 until 250).map { Candle(50000.0, 10.0, it.toLong()) }
  val result = SignalEngine.analyze(candles)
  assertTrue(result.rsi.isFinite()); assertTrue(result.score in 0..100)
  assertTrue(result.action in listOf("BUY", "SELL", "HOLD"))
 }
}