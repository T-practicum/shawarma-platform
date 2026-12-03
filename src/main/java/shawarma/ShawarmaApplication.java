package shawarma;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ShawarmaApplication {

    public static void main(String[] args) {
        System.out.println("Project is run");
        SpringApplication.run(ShawarmaApplication.class, args);
    }
}
