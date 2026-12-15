package com.main.LinkSphere_Backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class LinkSphereBackendApplication {

	public static void main(String[] args) {
		normalizeKafkaCaCert();
		SpringApplication.run(LinkSphereBackendApplication.class, args);
	}

	private static void normalizeKafkaCaCert() {
		String raw = System.getenv("KAFKA_CA_CERT");
		if (raw == null || raw.isBlank()) {
			return;
		}
		// Leave already-valid multi-line PEMs untouched (e.g., production/Render)
		if (raw.contains("-----BEGIN CERTIFICATE-----") && raw.contains("\n") && !raw.contains("\\=")) {
			return;
		}
		String body = raw
				.replace("-----BEGIN CERTIFICATE-----", "")
				.replace("-----END CERTIFICATE-----", "")
				.replace("\\n", "")
				.replace("\\=", "=")
				.replaceAll("\\s+", "");

		StringBuilder pem = new StringBuilder("-----BEGIN CERTIFICATE-----\n");
		for (int i = 0; i < body.length(); i += 64) {
			pem.append(body, i, Math.min(i + 64, body.length())).append('\n');
		}
		pem.append("-----END CERTIFICATE-----\n");

		System.setProperty("KAFKA_CA_CERT", pem.toString());
	}
}