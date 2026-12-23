# Jackson 3 Errors in Spring Boot 4

Companion project for the "Jackson 3 Errors in Spring Boot 4" article on
[stevenpg.com](https://stevenpg.com/posts/jackson-3-spring-boot-4-errors).
Every error in the article is reproduced by a test here, and every fix is
proven by a test next to it.

For a side-by-side tour of the Jackson 2 and Jackson 3 APIs, see the
[Jackson 2 to 3 migration guide](../jackson-2-to-3-migration-guide) project.
This one only covers what breaks.

## Run it

You need JDK 21. Nothing else, no Docker.

```bash
./gradlew test
```

Each run rewrites the files in `captured/`. The article quotes those files, so
`git diff captured/` shows you whether a newer Boot or Jackson version changed a
message.

## Modules

All four modules compile the same app from `shared/`. Only the dependencies differ.

| Module | Spring Boot | Jackson | What it shows |
|---|---|---|---|
| `boot35-baseline` | 3.5.16 | 2.21.4 | How the code behaved before the upgrade |
| `boot42-jackson3` | 4.2.1 | 3.1.9 | A plain upgrade, with only Jackson 3 |
| `boot42-stray-jackson2` | 4.2.1 | 3.1.9 and 2.21.9 | Another library put Jackson 2 on the classpath |
| `boot42-both-jacksons` | 4.2.1 | 3.1.9 and 2.21.9 | Staying on Jackson 2 with `spring-boot-jackson2` |

`snippets/broken` holds the files that do not compile, and `snippets/fixed` holds
the same files after the fix. `CompileErrorsTest` runs the real `javac` on both.
The fixed ones have to compile with `-Xlint:all -Werror`.

## Where to find each error

| Error or symptom | Test |
|---|---|
| Custom `@Bean ObjectMapper` ignored | `boot42-jackson3` `CustomObjectMapperTest` |
| `registerModule`, `configure`, `copy` missing | `boot42-jackson3` `CompileErrorsTest`, `ImmutableMapperTest` |
| `package com.fasterxml.jackson.databind does not exist` | `boot42-jackson3` `CompileErrorsTest` |
| `ObjectMapper` bean could not be found | `boot42-stray-jackson2` `StrayJackson2Test` |
| Old `@JsonSerialize` ignored, Jackson 2 `JsonNode` responses | `boot42-stray-jackson2` `StrayJackson2Test` |
| `JsonProcessingException`, `catch (IOException)` | `boot42-jackson3` `ExceptionsTest` |
| `JsonDeserializer`, `JsonSerializer`, stricter `JsonNode` | `boot42-jackson3` `SerializersTest` |
| `JavaTimeModule`, date properties | `boot42-jackson3` `DatesTest` |
| `Cannot map null into type int` | `boot42-jackson3` `NullPrimitivesTest` |
| Boot class and property renames | `boot42-jackson3` `BootPropertiesTest` |
| Different JSON with no error | `boot42-jackson3` `ChangedDefaultsTest` |
| Staying on Jackson 2 | `boot42-both-jacksons` `BothJacksonsTest` |
