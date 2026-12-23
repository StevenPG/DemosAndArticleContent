package com.stevenpg.jacksonerrors;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/** No component scanning, so each test decides exactly which beans exist. */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(DemoController.class)
public class DemoApp {
}
