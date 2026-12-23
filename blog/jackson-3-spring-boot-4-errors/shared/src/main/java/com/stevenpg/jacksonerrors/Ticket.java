package com.stevenpg.jacksonerrors;

/** A plain bean whose field order is not alphabetical, with an enum that overrides toString(). */
public class Ticket {

    public enum Status {
        OPEN, CLOSED;

        @Override
        public String toString() {
            return name().charAt(0) + name().substring(1).toLowerCase();
        }
    }

    private String title = "Broken build";
    private Status status = Status.OPEN;
    private int assigneeId = 7;

    public String getTitle() {
        return title;
    }

    public Status getStatus() {
        return status;
    }

    public int getAssigneeId() {
        return assigneeId;
    }
}
