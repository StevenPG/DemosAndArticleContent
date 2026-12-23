import tools.jackson.annotation.JsonProperty;

record AnnotationsRenamedToo(@JsonProperty("first_name") String firstName) {
}
