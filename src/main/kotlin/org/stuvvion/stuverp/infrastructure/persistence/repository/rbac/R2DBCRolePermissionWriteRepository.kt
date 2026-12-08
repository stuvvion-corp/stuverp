package org.stuvvion.stuverp.infrastructure.persistence.repository.rbac

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RolePermissionEntity
import java.util.UUID

@Repository
class R2DBCRolePermissionWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val db: DatabaseClient
) {

    suspend fun save(entity: RolePermissionEntity): RolePermissionEntity {
        val id = entity.id ?: UUID.randomUUID()
        db.sql("""
            INSERT INTO role_permissions(id, role_id, permission_id)
            VALUES (:id, :roleId, :permissionId)
            ON CONFLICT (role_id, permission_id) DO NOTHING
        """)
            .bind("id", id)
            .bind("roleId", entity.roleId)
            .bind("permissionId", entity.permissionId)
            .then().awaitSingleOrNull()
        return entity.copy(id = id)
    }

    suspend fun delete(roleId: UUID, permissionId: UUID) {
        db.sql("DELETE FROM role_permissions WHERE role_id = :roleId AND permission_id = :permissionId")
            .bind("roleId", roleId)
            .bind("permissionId", permissionId)
            .then().awaitSingleOrNull()
    }
}