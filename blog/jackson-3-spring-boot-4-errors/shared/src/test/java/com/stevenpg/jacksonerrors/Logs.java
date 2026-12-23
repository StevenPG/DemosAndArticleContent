package com.stevenpg.jacksonerrors;

import java.util.stream.Collectors;

/** Pulls the interesting part out of console output and drops timestamps, PIDs and stack frames. */
public final class Logs {

    private Logs() {
    }

    /** The "APPLICATION FAILED TO START" report, without the stack trace that follows it. */
    public static String failureReport(CharSequence output) {
        String text = output.toString();
        int start = text.lastIndexOf("***************************\nAPPLICATION FAILED TO START");
        if (start < 0) {
            return "";
        }
        return text.substring(start).lines()
                .takeWhile(line -> !line.startsWith("\tat ") && !line.matches("^[\\w.]+(Exception|Error): .*") && !line.matches("^\\d{4}-.*"))
                .collect(Collectors.joining("\n")).strip();
    }

    /** Matching log lines, cut down to "logger : message". */
    public static String lines(CharSequence output, String containing) {
        return output.toString().lines()
                .filter(line -> line.matches("^\\d{4}-.*") && line.contains(containing))
                .map(line -> line.replaceFirst("^\\S+\\s+(\\w+) .*?\\] ", "$1 "))
                .collect(Collectors.joining("\n"));
    }
}
