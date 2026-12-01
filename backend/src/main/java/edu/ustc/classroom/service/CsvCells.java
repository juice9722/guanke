package edu.ustc.classroom.service;

/** Shared CSV cell escaping for report and classroom exports: quotes, doubled quotes, and neutralized formula prefixes. */
public final class CsvCells {
    private CsvCells() { }
    public static String cell(String value) {
        String text = value == null ? "" : value;
        if (text.stripLeading().matches("^[=+@\\t\\r-].*")) { text = "'" + text; }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
