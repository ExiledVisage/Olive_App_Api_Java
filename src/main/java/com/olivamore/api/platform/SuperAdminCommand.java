package com.olivamore.api.platform;

import com.olivamore.api.identity.Accounts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Bos veritabaninda ilk super admin ya da unutulan super admin sifresi (docs/MULTI_TENANCY.md); is bitince uygulama
 * kapanir. Sifre ekrandan sorulur (konsol yoksa standart girdinin ilk satiri): koda, dosyaya ve komut gecmisine
 * yazilmaz.
 * <pre>
 * java -jar olive-api.jar --server.port=0 --create-super-admin --email=... --name="..."
 * java -jar olive-api.jar --server.port=0 --reset-super-admin-password --email=...
 * </pre>
 * Ayni e-posta varsa ikinci hesap acilmaz. Sifre sifirlaninca super adminin acik oturumlari kapanir.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SuperAdminCommand implements ApplicationRunner {

	static final String CREATE = "create-super-admin";
	static final String RESET = "reset-super-admin-password";
	private static final int MIN_PASSWORD = 8;

	private final Accounts accounts;
	private final ConfigurableApplicationContext context;

	@Override
	public void run(ApplicationArguments args) {
		boolean create = args.containsOption(CREATE);
		if (!create && !args.containsOption(RESET)) {
			return;
		}
		int exitCode = 1;
		try {
			exitCode = create ? create(option(args, "email"), option(args, "name")) : reset(option(args, "email"));
		}
		catch (IOException e) {
			log.error("Sifre okunamadi", e);
		}
		finally {
			int code = exitCode;
			System.exit(SpringApplication.exit(context, () -> code));
		}
	}

	private int create(String email, String name) throws IOException {
		if (email == null || name == null) {
			log.error("Kullanim: --{} --email=... --name=\"...\"", CREATE);
			return 1;
		}
		if (accounts.emailTaken(email)) {
			log.error("{} zaten kayitli; ikinci hesap acilmadi. Sifre icin: --{}", email, RESET);
			return 1;
		}
		String password = password();
		if (password == null) {
			return 1;
		}
		long id = accounts.createSuperAdmin(name, email, password);
		log.info("Super admin acildi: {} (id {})", email, id);
		return 0;
	}

	private int reset(String email) throws IOException {
		if (email == null) {
			log.error("Kullanim: --{} --email=...", RESET);
			return 1;
		}
		String password = password();
		if (password == null) {
			return 1;
		}
		if (!accounts.resetSuperAdminPassword(email, password)) {
			log.error("{} adinda super admin yok", email);
			return 1;
		}
		log.info("Super admin sifresi degisti, acik oturumlari kapandi: {}", email);
		return 0;
	}

	/** Konsolda iki kez sorulur; konsol yoksa standart girdinin ilk satiri. */
	private static String password() throws IOException {
		Console console = System.console();
		String password;
		if (console != null) {
			char[] first = console.readPassword("Sifre: ");
			char[] second = console.readPassword("Sifre (tekrar): ");
			if (first == null || second == null || !Arrays.equals(first, second)) {
				log.error("Sifreler uyusmuyor");
				return null;
			}
			password = new String(first);
		} else {
			password = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
		}
		if (password == null || password.length() < MIN_PASSWORD) {
			log.error("Sifre en az {} karakter olmali", MIN_PASSWORD);
			return null;
		}
		return password;
	}

	private static String option(ApplicationArguments args, String name) {
		List<String> values = args.getOptionValues(name);
		return values == null || values.isEmpty() || values.getFirst().isBlank() ? null : values.getFirst().strip();
	}

}
