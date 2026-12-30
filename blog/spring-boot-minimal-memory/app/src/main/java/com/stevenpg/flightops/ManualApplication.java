package com.stevenpg.flightops;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizationAutoConfiguration;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.SharedEntityManagerCreator;

/**
 * The same application wired by hand. There is no component scan and no auto-configuration
 * discovery: every configuration class is listed, and the service, controller and repositories are
 * created in {@code @Bean} methods.
 *
 * <p>Run it from the same jar: {@code java -cp app.jar com.stevenpg.flightops.ManualApplication}
 */
@AutoConfigurationPackage
@ImportAutoConfiguration({
        TomcatServletWebServerAutoConfiguration.class,
        DispatcherServletAutoConfiguration.class,
        WebMvcAutoConfiguration.class,
        HttpMessageConvertersAutoConfiguration.class,
        JacksonAutoConfiguration.class,
        ValidationAutoConfiguration.class,
        DataSourceAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionManagerCustomizationAutoConfiguration.class,
        TransactionAutoConfiguration.class
})
public class ManualApplication {

    public static void main(String[] args) {
        SpringApplication.run(ManualApplication.class, args);
    }

    @Bean
    static JpaRepositoryFactory repositories(EntityManagerFactory emf) {
        return new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
    }

    @Bean
    static FlightService flightService(JpaRepositoryFactory repositories) {
        return new FlightService(repositories.getRepository(FlightRepository.class),
                repositories.getRepository(AircraftRepository.class),
                repositories.getRepository(AirportRepository.class));
    }

    @Bean
    static FlightController flightController(FlightService service) {
        return new FlightController(service);
    }
}
