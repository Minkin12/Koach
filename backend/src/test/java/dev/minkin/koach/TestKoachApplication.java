package dev.minkin.koach;

import org.springframework.boot.SpringApplication;

public class TestKoachApplication {

    public static void main(String[] args) {
        SpringApplication.from(KoachApplication::main).with(TestcontainersConfiguration.class).run(args);
    }

}
