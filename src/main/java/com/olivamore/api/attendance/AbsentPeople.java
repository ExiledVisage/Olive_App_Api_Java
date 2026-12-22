package com.olivamore.api.attendance;

import com.olivamore.api.shared.time.Timestamps;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bugun plani basladigi halde gelmeyenler, fabrika fabrika (sirket geneli Uyarilar, docs/COMPANY_OVERVIEW.md 7).
 * Kural Kisiler sayfasindakiyle ayni ("gelmedi"); yalniz planin basindan {@code grace} gecmis olanlar sayilir.
 */
@Service
public class AbsentPeople {

	/**
	 * @param names   gelmeyenler, ada gore
	 * @param since   en erken plan basi
	 */
	public record FactoryAbsent(long factoryId, String factory, List<String> names, LocalDateTime since) {
	}

	private final CompanyPeople people;

	AbsentPeople(CompanyPeople people) {
		this.people = people;
	}

	@Transactional(readOnly = true)
	public List<FactoryAbsent> absent(Duration grace) {
		CompanyPeople.People all = people.people();
		LocalDateTime limit = Timestamps.now().minus(grace);
		Map<String, Long> ids = new HashMap<>();
		Map<Long, List<CompanyPeople.Person>> byFactory = new LinkedHashMap<>();
		all.factories().forEach(f -> {
			ids.put(f.name(), f.id());
			byFactory.put(f.id(), new ArrayList<>());
		});
		for (CompanyPeople.Person person : all.people()) {
			if (!person.state().equals("absent") || person.since() == null || person.since().isAfter(limit)) {
				continue;
			}
			person.factories().stream().map(ids::get).filter(id -> id != null)
				.forEach(id -> byFactory.get(id).add(person));
		}
		List<FactoryAbsent> result = new ArrayList<>();
		all.factories().forEach(f -> {
			List<CompanyPeople.Person> absent = byFactory.get(f.id());
			if (absent.isEmpty()) {
				return;
			}
			LocalDateTime since = absent.stream().map(CompanyPeople.Person::since).min(LocalDateTime::compareTo)
				.orElse(null);
			result.add(new FactoryAbsent(f.id(), f.name(), absent.stream().map(CompanyPeople.Person::name).toList(),
				since));
		});
		return result;
	}

}
