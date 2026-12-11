package dev.partsreserve;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PartsReserveApplication {

    public static void main(String[] args) {
        SpringApplication.run(PartsReserveApplication.class, args);
    }

    @Bean
    Clock inventoryClock() {
        return Clock.systemUTC();
    }
}
