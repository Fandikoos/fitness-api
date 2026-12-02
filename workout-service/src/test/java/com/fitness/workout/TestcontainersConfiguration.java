package com.fitness.workout;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.security.SecureRandom;
import java.util.Base64;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	MySQLContainer mysqlContainer() {
		return new MySQLContainer(DockerImageName.parse("mysql:latest"));
	}

	/**
	 * Secreto JWT para los tests, generado al azar en cada ejecución.
	 *
	 * application.properties exige app.jwt.secret=${JWT_SECRET}, y en los tests no hay esa
	 * variable de entorno. En vez de versionar un secreto "de test" (que acaba copiándose a
	 * otros sitios), DynamicPropertyRegistrar añade la propiedad al Environment antes de que
	 * se cree JwtProperties. Los tests firman y validan con la misma clave, así que da igual
	 * cuál sea mientras tenga 256 bits.
	 */
	@Bean
	DynamicPropertyRegistrar jwtSecretProperty() {
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		String secret = Base64.getEncoder().encodeToString(key);
		return registry -> registry.add("app.jwt.secret", () -> secret);
	}

}
