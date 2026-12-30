package com.stevenpg.flightops;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class Airport {

    @Id
    private Long id;
    private String icao;
    private String name;
    private double lat;
    private double lon;

    protected Airport() {
    }

    public Long getId() {
        return id;
    }

    public String getIcao() {
        return icao;
    }

    public String getName() {
        return name;
    }

    public double getLat() {
        return lat;
    }

    public double getLon() {
        return lon;
    }
}
