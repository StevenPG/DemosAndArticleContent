-- Schema and a fixed data set: 200 airports, 500 aircraft, 50,000 flights.
create table airport (
    id bigint primary key, icao text not null unique, name text not null,
    lat double precision not null, lon double precision not null);
create table aircraft (
    id bigint primary key, tail_number text not null unique, model text not null, seats int not null);
create table flight (
    id bigint primary key, callsign text not null, status text not null,
    aircraft_id bigint not null references aircraft, origin_id bigint not null references airport,
    destination_id bigint not null references airport, departure timestamptz not null,
    arrival timestamptz not null, passengers int not null, version int not null default 0);

insert into airport
select i, 'K' || lpad(i::text, 3, '0'), 'Regional Airport ' || i, 25 + (i * 7 % 240) / 10.0, -120 + (i * 13 % 500) / 10.0
from generate_series(1, 200) i;

insert into aircraft
select i, 'N' || lpad(i::text, 4, '0') || 'SP', (array['A320neo','B737-8','E175','CRJ-900','A220-300'])[1 + i % 5], 76 + i % 5 * 28
from generate_series(1, 500) i;

insert into flight
select i, 'SPG' || i % 10000, (array['SCHEDULED','BOARDING','AIRBORNE','LANDED','CANCELLED'])[1 + i % 5],
       1 + i * 7 % 500, 1 + i * 11 % 200, 1 + (i * 11 + 37) % 200,
       timestamptz '2026-01-01' + i * interval '9 minutes', timestamptz '2026-01-01' + i * interval '9 minutes' + interval '2 hours',
       40 + i % 130, 0
from generate_series(1, 50000) i;

create index flight_status_id on flight (status, id);
create index flight_aircraft on flight (aircraft_id);
-- Hibernate's pooled optimizer hands out (value - 49) .. value, so start one block above the seed data.
create sequence flight_seq start with 50100 increment by 50;
analyze;
