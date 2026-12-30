package com.stevenpg.flightops;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class Aircraft {

    @Id
    private Long id;
    private String tailNumber;
    private String model;
    private int seats;

    protected Aircraft() {
    }

    public Long getId() {
        return id;
    }

    public String getTailNumber() {
        return tailNumber;
    }

    public String getModel() {
        return model;
    }

    public int getSeats() {
        return seats;
    }
}
