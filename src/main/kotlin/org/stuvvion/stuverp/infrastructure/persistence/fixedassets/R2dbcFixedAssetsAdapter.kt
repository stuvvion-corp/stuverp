package org.stuvvion.stuverp.infrastructure.persistence.fixedassets

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.assets.*
import org.stuvvion.stuverp.core.port.output.assetsfa.FixedAssetsRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id; activeLocked requiere transacción. */
@Component
class R2dbcFixedAssetsAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : FixedAssetsRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun toAsset(r: Readable) = Asset(r.uuid("id"), r.uuid("tenant_id"), r.str("code"), r.str("name"), r.str("asset_account"), r.get("in_service_date", LocalDate::class.java)!!,
        r.dec("cost"), r.dec("residual_value"), r.get("life_months", Integer::class.java)!!.toInt(), r.dec("accumulated"), AssetStatus.valueOf(r.str("status")), r.uuid("created_by"))

    override suspend fun insert(a: Asset) =
        db.sql("""INSERT INTO fa_assets (id, tenant_id, code, name, asset_account, in_service_date, cost, residual_value, life_months, accumulated, status, created_by)
                  VALUES (:id, :t, :c, :n, :ac, :d, :co, :r, :l, 0, 'ACTIVE', :cb) ON CONFLICT (tenant_id, code) DO NOTHING""")
            .bind("id", a.id).bind("t", a.tenantId).bind("c", a.code).bind("n", a.name).bind("ac", a.assetAccount).bind("d", a.inServiceDate).bind("co", a.cost).bind("r", a.residualValue)
            .bind("l", a.lifeMonths).bind("cb", a.createdBy).fetch().awaitRowsUpdated() > 0
    override suspend fun asset(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM fa_assets WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toAsset).awaitOneOrNull()
    override suspend fun assets(tenantId: UUID, activeOnly: Boolean) =
        db.sql("SELECT * FROM fa_assets WHERE tenant_id = :t AND (NOT :a OR status = 'ACTIVE') ORDER BY code").bind("t", tenantId).bind("a", activeOnly).map(::toAsset).flow().toList()
    override suspend fun activeLocked(tenantId: UUID) =
        db.sql("SELECT * FROM fa_assets WHERE tenant_id = :t AND status = 'ACTIVE' ORDER BY code FOR UPDATE").bind("t", tenantId).map(::toAsset).flow().toList()
    override suspend fun registerDepreciation(tenantId: UUID, assetId: UUID, period: LocalDate, amount: BigDecimal) =
        db.sql("INSERT INTO fa_depreciations (asset_id, period, tenant_id, amount) VALUES (:a, :p, :t, :m) ON CONFLICT (asset_id, period) DO NOTHING")
            .bind("a", assetId).bind("p", period).bind("t", tenantId).bind("m", amount).fetch().awaitRowsUpdated() > 0
    override suspend fun setAccumulated(tenantId: UUID, id: UUID, accumulated: BigDecimal) {
        db.sql("UPDATE fa_assets SET accumulated = :a WHERE tenant_id = :t AND id = :id").bind("a", accumulated).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun markDisposed(tenantId: UUID, id: UUID) {
        db.sql("UPDATE fa_assets SET status = 'DISPOSED' WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
}
