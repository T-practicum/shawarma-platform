package shawarma;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ShawarmaApplication {

    public static void main(String[] args) {
        SpringApplication.run(ShawarmaApplication.class, args);
    }
}
