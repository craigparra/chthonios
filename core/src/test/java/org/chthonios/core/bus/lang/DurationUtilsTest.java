package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.DurationUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.context.ActiveProfiles;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_UNIT_TEST)
class DurationUtilsTest {

    // ── convertToApproximateAge ──────────────────────────────────────────────

    @ParameterizedTest(name = "convertToApproximateAge({0}) = {1}")
    @CsvSource({
        "172800000,  2d",   // 2 days
        "7200000,    2h",   // 2 hours
        "120000,     2m",   // 2 minutes
        "2000,       2s",   // 2 seconds
        "500,        500ms", // sub-second — format string is %02dms so 500→"500ms"
    })
    void convertToApproximateAge_returnsCorrectLabel(long millis, String expected) {
        assertEquals(expected.trim(), DurationUtils.convertToApproximateAge(millis));
    }

    // ── convertToIso8601 ─────────────────────────────────────────────────────

    @ParameterizedTest(name = "convertToIso8601({0}) = {1}")
    @CsvSource({
        "30s,   PT30S",
        "15m,   PT15M",
        "10h,   PT10H",
        "2d,    P2D",
        "1w,    P7D",
        "1M,    P31D",
        "1y,    P366D",
        "2d3h,  P2DT3H",
        "1h30m, PT1H30M",
        "P2DT3H4M, P2DT3H4M",   // ISO passthrough
    })
    void convertToIso8601_returnsExpectedIso(String input, String expected) {
        assertEquals(expected.trim(), DurationUtils.convertToIso8601(input));
    }

    @Test
    void convertToIso8601_nullInput_returnsZeroDuration() {
        assertEquals("PT", DurationUtils.convertToIso8601(null));
    }

    @Test
    void convertToIso8601_emptyInput_returnsZeroDuration() {
        assertEquals("PT", DurationUtils.convertToIso8601(""));
    }

    // ── toDuration ───────────────────────────────────────────────────────────

    @ParameterizedTest(name = "toDuration({0}).toMinutes() = {1}")
    @CsvSource({
        "30m, 30",
        "1h,  60",
        "2h,  120",
        "1d,  1440",
    })
    void toDuration_parsesDurationCorrectly(String input, long expectedMinutes) {
        assertEquals(expectedMinutes, DurationUtils.toDuration(input).toMinutes());
    }

    // ── toMinutes ────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "toMinutes({0}) = {1}")
    @CsvSource({
        "30m, 30",
        "1h,  60",
        "1d,  1440",
        "1w,  10080",
    })
    void toMinutes_returnsCorrectMinuteCount(String input, long expected) {
        assertEquals(expected, DurationUtils.toMinutes(input));
    }

    // ── parseDurationToMinutes (deprecated) ──────────────────────────────────

    @ParameterizedTest(name = "parseDurationToMinutes({0}) = {1}")
    @CsvSource({
        "30m, 30",
        "2h,  120",
    })
    @SuppressWarnings("deprecation")
    void parseDurationToMinutes_delegatesToToMinutes(String input, long expected) {
        assertEquals(expected, DurationUtils.parseDurationToMinutes(input));
    }

    // ── isValid ──────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "isValid({0}) = {1}")
    @CsvSource({
        "30s,   true",
        "1h,    true",
        "2d3h,  true",
        "P2D,   true",
        "bad,   false",
        "'',    false",  // empty → convertToIso8601("") → "PT" → Duration.parse("PT") throws → false
    })
    void isValid_returnsCorrectValidationResult(String input, boolean expected) {
        assertEquals(expected, DurationUtils.isValid(input));
    }

    // ── isValidDuration ──────────────────────────────────────────────────────

    @ParameterizedTest(name = "isValidDuration({0},{1},{2}) = {3}")
    @CsvSource({
        "30m, 5m,  1h,   true",
        "5m,  10m, 1h,   false",
        "2h,  5m,  1h,   false",
        "1h,  1h,  1h,   true",   // boundary inclusive
    })
    void isValidDuration_respectsMinMaxBounds(String req, String min, String max, boolean expected) {
        assertEquals(expected, DurationUtils.isValidDuration(req, min, max));
    }

    @Test
    void isValidDuration_invalidInput_returnsFalse() {
        assertFalse(DurationUtils.isValidDuration("bad", "5m", "1h"));
    }

    // ── calculateExpiryTime ──────────────────────────────────────────────────

    @Test
    void calculateExpiryTime_returnsFutureInstant() {
        ZonedDateTime before = ZonedDateTime.now(ZoneOffset.UTC);
        ZonedDateTime expiry = DurationUtils.calculateExpiryTime("1h");
        ZonedDateTime after = ZonedDateTime.now(ZoneOffset.UTC).plusHours(1).plusSeconds(5);
        assertTrue(expiry.isAfter(before));
        assertTrue(expiry.isBefore(after));
    }

    // ── formatToBrisbaneTime ─────────────────────────────────────────────────

    @Test
    void formatToBrisbaneTime_returnsAESTZoneString() {
        ZonedDateTime utc = ZonedDateTime.of(2024, 6, 15, 10, 30, 0, 0, ZoneOffset.UTC);
        String result = DurationUtils.formatToBrisbaneTime(utc);
        // Brisbane is UTC+10 (no daylight saving)
        assertTrue(result.contains("AEST"), "expected AEST in formatted string, got: " + result);
        assertTrue(result.startsWith("2024-06-15 20:30:00"), "unexpected time: " + result);
    }

    // ── sinceEpochSecond ─────────────────────────────────────────────────────

    @Test
    void sinceEpochSecond_returnsPastEpochSecond() {
        long before = ZonedDateTime.now(ZoneOffset.UTC).toEpochSecond();
        long since = DurationUtils.sinceEpochSecond("1m");
        assertTrue(since < before, "sinceEpochSecond should be in the past");
    }

    // ── untilEpochSecond ─────────────────────────────────────────────────────

    @Test
    void untilEpochSecond_returnsFutureEpochSecond() {
        long now = ZonedDateTime.now(ZoneOffset.UTC).toEpochSecond();
        long until = DurationUtils.untilEpochSecond("1m");
        assertTrue(until > now, "untilEpochSecond should be in the future");
    }

    // ── toMillis ─────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "toMillis({0}) = {1}")
    @CsvSource({
        "1s,   1000",
        "1m,   60000",
        "1h,   3600000",
    })
    void toMillis_returnsCorrectMilliseconds(String input, long expected) {
        assertEquals(expected, DurationUtils.toMillis(input));
    }
}
