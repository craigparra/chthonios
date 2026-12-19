package org.chthonios.cli.bus;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.chthonios.core.lang.DurationUtils;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.chthonios.iac.model.core.Resource.Annotations.*;

/**
 * Lays out lists that IAC's own {@code ctl(get)} table can't show: several kinds together, and revisions.
 *
 * @since 1.0.0
 */
final class ResourceTable {

    private ResourceTable() {
    }

    /** Returns the items of a resource list. */
    static List<JsonNode> items(JsonNode list) {
        return list.path("spec").path("items").valueStream().toList();
    }

    /** Whether IAC holds more than this page. */
    static boolean more(JsonNode list) {
        return list.path("metadata").path("continue").asBoolean(false);
    }

    /** Formats a resource list as a table of name, status and age. */
    static String resources(JsonNode list) {
        var rows = new ArrayList<String[]>();
        rows.add(new String[]{"NAME", "STATUS", "AGE"});
        for (var item : items(list)) {
            String created = annotation(item, CREATED_AT);
            rows.add(new String[]{item.path("kind").asString("") + "/" + item.path("metadata").path("name").asString(""),
                    annotation(item, STATE), NumberUtils.isDigits(created)
                    ? DurationUtils.convertToApproximateAge(System.currentTimeMillis() - Long.parseLong(created)) : "-"});
        }
        return layout(rows);
    }

    /** Formats a list of revisions as a table of revision, time, author and status. */
    static String history(JsonNode list) {
        var rows = new ArrayList<String[]>();
        rows.add(new String[]{"REVISION", "MODIFIED", "BY", "STATUS"});
        for (var item : items(list)) {
            String modified = annotation(item, MODIFIED_AT);
            rows.add(new String[]{annotation(item, REVISION),
                    NumberUtils.isDigits(modified) ? Instant.ofEpochMilli(Long.parseLong(modified)).toString() : modified,
                    annotation(item, MODIFIED_BY), annotation(item, STATE)});
        }
        return layout(rows);
    }

    private static String annotation(JsonNode item, String name) {
        String value = item.path("metadata").path("annotations").path(name).asString("");
        return value.isBlank() ? "-" : value;
    }

    /** Pads each column to its widest cell and joins the rows as lines. */
    static String layout(List<String[]> rows) {
        var lines = new ArrayList<String>();
        for (var row : rows) {
            var line = new StringBuilder();
            for (int column = 0; column < row.length; column++) {
                int at = column;
                int width = rows.stream().mapToInt(cells -> cells[at].length()).max().orElse(0) + 3;
                line.append(StringUtils.rightPad(row[column], width));
            }
            lines.add(line.toString().stripTrailing());
        }
        return String.join("\n", lines);
    }
}
