package app;

/** The outcome of a cell: an integer value, or an error. */
record Result(long value, Error error) {
    enum Error {
        PARSE, CYCLE, REF, DIV0, OVERFLOW
    }

    static Result of(long value) {
        return new Result(value, null);
    }

    static Result of(Error error) {
        return new Result(0, error);
    }

    @Override
    public String toString() {
        return error == null ? Long.toString(value) : "#" + error;
    }
}
