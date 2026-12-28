package com.fitness.workout;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	MySQLContainer mysqlContainer() {
		return new MySQLContainer(DockerImageName.parse("mysql:latest"));
	}

	/**
	 * Par de claves RSA para los tests, generado en cada ejecución.
	 *
	 * application.properties espera las rutas de los PEM en variables de entorno que en los tests no
	 * existen. En vez de versionar claves "de test" (que acaban copiándose a otros sitios),
	 * DynamicPropertyRegistrar añade las propiedades antes de que se cree JwtProperties.
	 * Spring Security admite una ruta o, como aquí, el propio texto del PEM.
	 */
	@Bean
	DynamicPropertyRegistrar jwtKeyProperties() throws NoSuchAlgorithmException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair keyPair = generator.generateKeyPair();
		// getEncoded() ya devuelve PKCS#8 (privada) y X.509 (pública), los formatos que lee Spring.
		String privatePem = toPem("PRIVATE KEY", keyPair.getPrivate());
		String publicPem = toPem("PUBLIC KEY", keyPair.getPublic());
		return registry -> {
			registry.add("app.jwt.private-key", () -> privatePem);
			registry.add("app.jwt.public-key", () -> publicPem);
		};
	}

	private static String toPem(String type, Key key) {
		String base64 = Base64.getMimeEncoder().encodeToString(key.getEncoded());
		return "-----BEGIN %s-----\n%s\n-----END %s-----\n".formatted(type, base64, type);
	}

}
