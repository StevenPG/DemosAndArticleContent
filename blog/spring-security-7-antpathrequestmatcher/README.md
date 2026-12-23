# Replacing AntPathRequestMatcher in Spring Security 7

Demo for the blog post at https://stevenpg.com/posts/spring-security-7-antpathrequestmatcher/.

| Module | Spring Boot | Spring Security | What it shows |
|---|---|---|---|
| `security-6.5` | 3.5.16 | 6.5.11 | The old config with `AntPathRequestMatcher` and `MvcRequestMatcher` |
| `security-7` | 4.2.1 | 7.2.1 | The same rules after the migration |

Needs JDK 17 or newer. No Docker.

```bash
./mvnw test
```

- `SecurityConfigTests` is the same file in both modules. It proves the migrated config secures the same requests.
- `MatchingBehaviourTests` runs one rule at a time through MockMvc: slashes, `**`, case, missing leading slash.
- `ServletPathTests` uses a real embedded Tomcat with `spring.mvc.servlet.path=/mvc`.
- `UrlSetterTests` covers the `String` and `RequestMatcher` setters on the filters.

Tests marked `SECURITY RISK` in `security-7` show a rule that silently stops matching.

## See the messages yourself

The deprecation warnings on 6.5:

```bash
./mvnw -f security-6.5 clean compile
```

The compiler errors on 7 (this build fails on purpose):

```bash
./mvnw -f security-7 clean compile -Pold-matchers
```
