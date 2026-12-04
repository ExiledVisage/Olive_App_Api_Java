package com.olivamore.api.production.batchprocess;

import com.olivamore.api.identity.UserDirectory;
import com.olivamore.api.inventory.MaterialDirectory;
import com.olivamore.api.production.batchprocess.BatchProcessResponse.BatchSummary;
import com.olivamore.api.production.batchprocess.BatchProcessResponse.Settling;
import com.olivamore.api.production.batchprocess.BatchProcessResponse.UserSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Proses cevabinin baska modullerden okunan kisimlari. */
@Component
public class ProcessResponseQueries {

	private final JdbcClient jdbc;
	private final UserDirectory userDirectory;
	private final MaterialDirectory materials;

	ProcessResponseQueries(JdbcClient jdbc, UserDirectory userDirectory, MaterialDirectory materials) {
		this.jdbc = jdbc;
		this.userDirectory = userDirectory;
		this.materials = materials;
	}

	public Map<Long, UserSummary> users(Collection<Long> ids) {
		return userDirectory.users(ids).values().stream().collect(Collectors.toMap(UserDirectory.User::id,
			u -> new UserSummary(u.id(), u.name(), u.email())));
	}

	Map<Long, BatchSummary> batches(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Collections.emptyMap();
		}
		return jdbc.sql("select id, batch_code, status from production_batches where id in (:ids)").param("ids", ids)
			.query(BatchSummary.class).list().stream().collect(Collectors.toMap(BatchSummary::id, Function.identity()));
	}

	/** Proseslerin on dinlendirme tankina son giris hareketi: tank ve giris ani (cikis bos). */
	Map<Long, Settling> settlings(Collection<Long> processIds) {
		if (processIds.isEmpty()) {
			return Collections.emptyMap();
		}
		return jdbc.sql("""
			select distinct on (m.batch_process_id) m.batch_process_id, u.id as storage_unit_id,
				u.name as storage_unit_name, u.code as storage_unit_code,
				coalesce(m.moved_at, m.created_at) as entered_at
			from storage_movements m
			join storage_units u on u.id = m.storage_unit_id
			where m.batch_process_id in (:ids) and m.movement_type = 'IN' and u.kind = 'pre_settling'
			order by m.batch_process_id, m.id desc
			""").param("ids", processIds).query((rs, n) -> Map.entry(rs.getLong("batch_process_id"),
				new Settling(rs.getLong("storage_unit_id"), rs.getString("storage_unit_name"),
					rs.getString("storage_unit_code"), rs.getObject("entered_at", LocalDateTime.class), null)))
			.list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	/** Proses tarafindan yaratilan materyaller, satir sirasiyla. */
	Map<Long, List<Long>> materialsCreatedBy(Collection<Long> processIds) {
		return materials.createdBy(processIds);
	}

	/** Proses tarafindan kapatilan materyaller, satir sirasiyla. */
	Map<Long, List<Long>> materialsClosedBy(Collection<Long> processIds) {
		return materials.closedBy(processIds);
	}

}
