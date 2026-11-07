package shawarma;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest
@ActiveProfiles("security-test")
@Import(PostgresTestConfiguration.class)
class ShawarmaApplicationTests {

	@Test
	void contextLoads() {
	}

}
