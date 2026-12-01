package org.chthonios.core.lang;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>Utility class for parsing and handling Go-style duration strings</p>
 *
 * @since 1.0.0
 */
public class DurationUtils {
    private static final Pattern DURATION_COMPONENT_PATTERN = Pattern.compile("(\\d+)([smhdw])");

    private DurationUtils() {
    }

    /**
     * Converts a duration in milliseconds to a human-readable approximate age string.
     *
     * @param milliseconds the duration in milliseconds
     * @return a short human-readable string (e.g. {@code "2d"}, {@code "3h"}, {@code "15m"})
     */
    public static String convertToApproximateAge(long milliseconds) {
        Duration duration = Duration.ofMillis(milliseconds);
        long days = duration.toDays();
        long hours = duration.toHours();
        long minutes = duration.toMinutes();
        long seconds = duration.toSeconds();

        if (days > 1) return String.format("%dd", days);
        if (hours > 1) return String.format("%dh", hours);
        if (minutes > 1) return String.format("%dm", minutes);
        if (seconds > 1) return String.format("%ds", seconds);
        return String.format("%02dms", milliseconds);
    }

    /*
    Examples:
            "PT20.345S" -- parses as "20.345 seconds"
            "PT15M"     -- parses as "15 minutes" (where a minute is 60 seconds)
            "PT10H"     -- parses as "10 hours" (where an hour is 3600 seconds)
            "P2D"       -- parses as "2 days" (where a day is 24 hours or 86400 seconds)
            "P2DT3H4M"  -- parses as "2 days, 3 hours and 4 minutes"
            */
    /**
     * Converts a Go-style duration string (e.g. {@code "2d3h"}) to ISO-8601 duration format
     * (e.g. {@code "P2DT3H"}).
     *
     * @param duration the Go-style duration string to convert
     * @return the ISO-8601 duration string, or {@code "PT"} if the input is null or empty
     */
    public static String convertToIso8601(String duration) {
        if (duration == null || duration.isEmpty()) {
            return "PT"; // Return zero duration for null/empty input
        }
        if (!duration.isEmpty() && duration.charAt(0) == 'P') {
            return duration; // Return zero duration for null/empty input
        }

        StringBuilder daysPart = new StringBuilder("P");
        StringBuilder timePart = new StringBuilder("T");
        boolean hasTimePart = false;
        boolean hasDaysPart = false;

        Pattern pattern = Pattern.compile("(\\d+)([smhdwMy])");
        Matcher matcher = pattern.matcher(duration);

        int days = 0;
        while (matcher.find()) {
            String value = matcher.group(1);
            String unit = matcher.group(2);
            int numericValue = Integer.parseInt(value);

            switch (unit) {
                case "s":
                    timePart.append(numericValue).append("S");
                    hasTimePart = true;
                    break;
                case "m":
                    timePart.append(numericValue).append("M");
                    hasTimePart = true;
                    break;
                case "h":
                    timePart.append(numericValue).append("H");
                    hasTimePart = true;
                    break;
                case "d":
                    days = days + (numericValue);
                    hasDaysPart = true;
                    break;
                case "w":
                    days = days + (numericValue * 7);
                    hasDaysPart = true;
                    break;
                case "M":
                    days = days + (numericValue * 31);
                    hasDaysPart = true;
                    break;
                case "y","Y":
                    days = days + (numericValue * 366);
                    hasDaysPart = true;
                    break;
            }
        }
        if (hasDaysPart) {
            daysPart.append(days).append("D");
        }
        // Combine the parts correctly
        if (hasDaysPart) {
            return hasTimePart ? daysPart.toString() + timePart.toString() : daysPart.toString();
        } else {
            return hasTimePart ? "P" + timePart.toString() : "PT";
        }
    }


    /**
     * Calculates the duration
     *
     * @param duration the Go-style duration string
     * @return the parsed {@link Duration}
     */
    public static Duration toDuration(String duration) {
        return Duration.parse(convertToIso8601(duration));
    }

    /**
     * Parses a Go-style duration string to minutes
     *
     * @param duration the Go-style duration string
     * @return the duration in whole minutes
     * @deprecated use {@link #toMinutes(String)} instead
     */
    @Deprecated
    public static long parseDurationToMinutes(String duration) {
        return toDuration(duration).toMinutes();
    }

    /**
     * Parses a Go-style duration string to minutes
     *
     * @param duration the Go-style duration string
     * @return the duration in whole minutes
     */
    public static long toMinutes(String duration) {
        return toDuration(duration).toMinutes();
    }

    /**
     * Checks if a duration string is valid
     *
     * @param duration the Go-style duration string to validate
     * @return {@code true} if the string can be parsed; {@code false} otherwise
     */
    public static boolean isValid(String duration) {
        try {
            toDuration(duration);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks if a duration is valid (between min and max limits)
     *
     * @param requestedDuration the requested Go-style duration string
     * @param minLimit          the minimum allowed Go-style duration string (inclusive)
     * @param maxLimit          the maximum allowed Go-style duration string (inclusive)
     * @return {@code true} if {@code requestedDuration} is between {@code minLimit} and {@code maxLimit}
     */
    public static boolean isValidDuration(String requestedDuration, String minLimit, String maxLimit) {
        try {
            long requestedMinutes = toMinutes(requestedDuration);
            long minMinutes = toMinutes(minLimit);
            long maxMinutes = toMinutes(maxLimit);
            return requestedMinutes >= minMinutes && requestedMinutes <= maxMinutes;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Calculates expiration time based on a duration string
     *
     * @param duration the Go-style duration string representing the time-to-live
     * @return a {@link ZonedDateTime} in UTC representing the expiry instant
     */
    public static ZonedDateTime calculateExpiryTime(String duration) {
        return ZonedDateTime.now(ZoneOffset.UTC).plus(toDuration(duration));
    }

    /**
     * Converts a ZonedDateTime to Brisbane timezone and formats it as a readable string.
     *
     * @param utcTime The ZonedDateTime in any timezone (typically UTC)
     * @return A formatted string in Brisbane timezone with format "yyyy-MM-dd HH:mm:ss z"
     */
    public static String formatToBrisbaneTime(ZonedDateTime utcTime) {
        ZonedDateTime localExpiryTime = utcTime.withZoneSameInstant(ZoneId.of("Australia/Brisbane"));
        return localExpiryTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z"));
    }

    /**
     * Calculates the epoch second since the duration elapsed
     *
     * @param duration the Go-style duration string representing the elapsed time
     * @return the epoch second (UTC) at which the duration elapsed
     */
    public static long sinceEpochSecond(String duration) {
        return ZonedDateTime.now(ZoneOffset.UTC).minus(toDuration(duration)).toEpochSecond();
    }

    /**
     * Calculates the epoch second until the duration elapses
     *
     * @param duration the Go-style duration string representing the time-to-live
     * @return the epoch second (UTC) at which the duration will elapse
     */
    public static long untilEpochSecond(String duration) {
        return ZonedDateTime.now(ZoneOffset.UTC).plus(toDuration(duration)).toEpochSecond();
    }

    /**
     * Calculates the duration in millis
     *
     * @param duration the Go-style duration string
     * @return the duration in milliseconds
     */
    public static long toMillis(String duration) {
        return toDuration(duration).toMillis();
    }

}
