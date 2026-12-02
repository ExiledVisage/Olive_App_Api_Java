package com.olivamore.api.identity;

import java.util.UUID;

/**
 * Giris yapmis kullanici; controller parametresi olarak {@code @AuthenticationPrincipal} ile alinir.
 *
 * @param id         platform.users.id
 * @param sessionId  istegi dogrulayan oturum
 * @param companyId  kullanicinin sirketi; istekler bu sirketin semasinda calisir (bos: sirkete girmemis super admin)
 * @param superAdmin platform yoneticisi (docs/MULTI_TENANCY.md)
 * @param acting     super admin {@code companyId} sirketine admin olarak girmis
 */
public record CurrentUser(long id, String name, String email, UUID sessionId, Long companyId, boolean superAdmin,
	boolean acting) {
}
