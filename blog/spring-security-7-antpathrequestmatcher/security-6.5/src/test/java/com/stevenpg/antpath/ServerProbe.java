package com.stevenpg.antpath;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Same idea as {@link Probe}, on a real embedded Tomcat, for anything involving servlet mappings. */
final class ServerProbe implements AutoCloseable {

    private final ConfigurableApplicationContext context;

    ServerProbe(Class<?> config, String... properties) {
        String[] all = new String[properties.length + 1];
        System.arraycopy(properties, 0, all, 0, properties.length);
        all[properties.length] = "server.port=0";
        this.context = new SpringApplicationBuilder(config).properties(all).run();
    }

    String get(String path) throws Exception {
        return send("GET", path);
    }

    String send(String method, String path) throws Exception {
        String port = this.context.getEnvironment().getProperty("local.server.port");
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        String location = response.headers().firstValue("Location").map((l) -> " " + URI.create(l).getPath()).orElse("");
        return response.statusCode() + location;
    }

    @Override
    public void close() {
        this.context.close();
    }
}
