package com.vcm.crm.util;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Reloj de negocio. La numeración (año del correlativo), las fechas de emisión y
 * los cortes por día deben usar la hora de Lima y no la zona horaria de la JVM
 * (el contenedor suele correr en UTC, lo que hace que entre las 19:00 y las
 * 23:59 de Lima ya sea "mañana", y el 31 de diciembre cambie de año antes de
 * tiempo).
 */
public final class AppClock {

    /** Zona horaria de negocio. */
    public static final ZoneId LIMA = ZoneId.of("America/Lima");

    private static final Clock CLOCK = Clock.system(LIMA);

    private AppClock() {}

    public static LocalDate today() {
        return LocalDate.now(CLOCK);
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(CLOCK);
    }

    public static int year() {
        return today().getYear();
    }
}
