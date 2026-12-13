package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.postgresql.codec.Json
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOne
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.ai.*
import org.stuvvion.stuverp.core.port.output.hr.HrAiRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrAiAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrAiRepositoryPort {

    private val json = JsonMapper.builder().build()

    override suspend fun policy(tenantId: UUID): AiTenantPolicy? =
        db.sql("SELECT * FROM hr_ai_policies WHERE tenant_id = :t").bind("t", tenantId).map(::toPolicy).awaitOneOrNull()

    override suspend fun savePolicy(p: AiTenantPolicy, expectedVersion: Long?): AiTenantPolicy? {
        val sql = if (expectedVersion == null)
            """INSERT INTO hr_ai_policies (tenant_id, enabled, features, model, monthly_token_limit, user_daily_token_limit, input_cost_per_mtok,
                   output_cost_per_mtok, updated_by, version, updated_at) VALUES (:t, :en, :f, :m, :ml, :dl, :ic, :oc, :by, 0, :u) ON CONFLICT (tenant_id) DO NOTHING"""
        else
            """UPDATE hr_ai_policies SET enabled = :en, features = :f, model = :m, monthly_token_limit = :ml, user_daily_token_limit = :dl,
                   input_cost_per_mtok = :ic, output_cost_per_mtok = :oc, updated_by = :by, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND version = :ev"""
        var s = db.sql(sql).bind("t", p.tenantId).bind("en", p.enabled).bind("f", Json.of(json.writeValueAsString(p.features.map { it.name }.sorted())))
            .bindOrNull("m", p.model, String::class.java).bind("ml", p.monthlyTokenLimit).bind("dl", p.userDailyTokenLimit).bind("ic", p.inputCostPerMTok)
            .bind("oc", p.outputCostPerMTok).bind("by", p.updatedBy).bind("u", p.updatedAt.toOffset())
        if (expectedVersion != null) s = s.bind("ev", expectedVersion)
        val n = s.fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion?.plus(1) ?: 0)
    }

    @Suppress("UNCHECKED_CAST")
    private fun toPolicy(r: Readable) = AiTenantPolicy(
        r.uuid("tenant_id"), r.bool("enabled"),
        (json.readValue(r.get("features", Json::class.java)!!.asString(), List::class.java) as List<String>).mapNotNull { n -> AiFeature.entries.firstOrNull { it.name == n } }.toSet(),
        r.stringOrNull("model"), r.long("monthly_token_limit"), r.long("user_daily_token_limit"), r.decimalOrNull("input_cost_per_mtok")!!,
        r.decimalOrNull("output_cost_per_mtok")!!, r.uuid("updated_by"), r.long("version"), r.instant("updated_at"),
    )

    override suspend fun insertRun(r: AiRun) {
        db.sql(
            """INSERT INTO hr_ai_runs (id, tenant_id, user_id, feature, prompt_version, provider, model, input_tokens, output_tokens, cost_usd, status, latency_ms,
                   subject_type, subject_id, input_sha256, error, created_at)
               VALUES (:id, :t, :u, :f, :pv, :p, :m, :it, :ot, :c, :s, :l, :st, :si, :h, :e, :ca)"""
        ).bind("id", r.id).bind("t", r.tenantId).bind("u", r.userId).bind("f", r.feature.name).bind("pv", r.promptVersion).bind("p", r.provider)
            .bindOrNull("m", r.model, String::class.java).bind("it", r.inputTokens).bind("ot", r.outputTokens).bind("c", r.costUsd).bind("s", r.status.name)
            .bind("l", r.latencyMs).bindOrNull("st", r.subjectType, String::class.java).bindOrNull("si", r.subjectId, UUID::class.java).bind("h", r.inputSha256)
            .bindOrNull("e", r.error, String::class.java).bind("ca", r.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun usageSince(tenantId: UUID, userId: UUID?, since: Instant): AiUsage =
        db.sql("""SELECT COALESCE(SUM(input_tokens),0) AS i, COALESCE(SUM(output_tokens),0) AS o, COALESCE(SUM(cost_usd),0) AS c, COUNT(*) AS n
                  FROM hr_ai_runs WHERE tenant_id = :t AND created_at >= :s AND (CAST(:u AS UUID) IS NULL OR user_id = :u)""")
            .bind("t", tenantId).bind("s", since.toOffset()).bindOrNull("u", userId, UUID::class.java).map(::toUsage).awaitOne()

    override suspend fun usageByFeature(tenantId: UUID, since: Instant): Map<AiFeature, AiUsage> =
        db.sql("""SELECT feature, SUM(input_tokens) AS i, SUM(output_tokens) AS o, SUM(cost_usd) AS c, COUNT(*) AS n
                  FROM hr_ai_runs WHERE tenant_id = :t AND created_at >= :s GROUP BY feature""")
            .bind("t", tenantId).bind("s", since.toOffset()).map { r -> AiFeature.valueOf(r.string("feature")) to toUsage(r) }.flow().toList().toMap()

    private fun toUsage(r: Readable) = AiUsage(r.big("i").toLong(), r.big("o").toLong(), r.big("c"), r.long("n"))
    private fun Readable.big(col: String): BigDecimal = when (val v = get(col)) { is BigDecimal -> v; is Number -> BigDecimal(v.toString()); else -> BigDecimal.ZERO }

    override suspend fun runs(tenantId: UUID, since: Instant, limit: Int): List<AiRun> =
        db.sql("SELECT * FROM hr_ai_runs WHERE tenant_id = :t AND created_at >= :s ORDER BY created_at DESC LIMIT :l")
            .bind("t", tenantId).bind("s", since.toOffset()).bind("l", limit).map(::toRun).flow().toList()

    private fun toRun(r: Readable) = AiRun(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("user_id"), AiFeature.valueOf(r.string("feature")), r.string("prompt_version"), r.string("provider"),
        r.stringOrNull("model"), r.long("input_tokens"), r.long("output_tokens"), r.decimalOrNull("cost_usd")!!, AiRunStatus.valueOf(r.string("status")),
        r.long("latency_ms"), r.stringOrNull("subject_type"), r.uuidOrNull("subject_id"), r.string("input_sha256"), r.stringOrNull("error"), r.instant("created_at"),
    )

    override suspend fun insertSuggestion(s: AiSuggestion) {
        db.sql(
            """INSERT INTO hr_ai_suggestions (id, tenant_id, run_id, feature, subject_type, subject_id, input_sha256, content, status, requested_by, version, created_at)
               VALUES (:id, :t, :r, :f, :st, :si, :h, :c, :s, :rb, :v, :ca)"""
        ).bind("id", s.id).bind("t", s.tenantId).bind("r", s.runId).bind("f", s.feature.name).bind("st", s.subjectType).bind("si", s.subjectId)
            .bind("h", s.inputSha256).bind("c", s.content).bind("s", s.status.name).bind("rb", s.requestedBy).bind("v", s.version).bind("ca", s.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun findSuggestion(tenantId: UUID, id: UUID): AiSuggestion? =
        db.sql("SELECT * FROM hr_ai_suggestions WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toSuggestion).awaitOneOrNull()

    override suspend fun pendingSuggestion(tenantId: UUID, feature: AiFeature, subjectId: UUID, inputSha256: String): AiSuggestion? =
        db.sql("""SELECT * FROM hr_ai_suggestions WHERE tenant_id = :t AND feature = :f AND subject_id = :s AND input_sha256 = :h AND status = 'PENDING_REVIEW'
                  ORDER BY created_at DESC LIMIT 1""")
            .bind("t", tenantId).bind("f", feature.name).bind("s", subjectId).bind("h", inputSha256).map(::toSuggestion).awaitOneOrNull()

    override suspend fun suggestions(tenantId: UUID, subjectType: String?, subjectId: UUID?, status: SuggestionStatus?): List<AiSuggestion> =
        db.sql("""SELECT * FROM hr_ai_suggestions WHERE tenant_id = :t AND (CAST(:st AS VARCHAR) IS NULL OR subject_type = :st)
                  AND (CAST(:si AS UUID) IS NULL OR subject_id = :si) AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC LIMIT 500""")
            .bind("t", tenantId).bindOrNull("st", subjectType, String::class.java).bindOrNull("si", subjectId, UUID::class.java)
            .bindOrNull("s", status?.name, String::class.java).map(::toSuggestion).flow().toList()

    override suspend fun updateSuggestion(s: AiSuggestion, expectedVersion: Long): AiSuggestion? {
        val n = db.sql(
            """UPDATE hr_ai_suggestions SET status = :s, reviewed_by = :rb, reviewed_at = :ra, review_note = :rn, final_content = :fc, version = version + 1
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ).bind("s", s.status.name).bindOrNull("rb", s.reviewedBy, UUID::class.java).bindOrNull("ra", s.reviewedAt?.toOffset(), OffsetDateTime::class.java)
            .bindOrNull("rn", s.reviewNote, String::class.java).bindOrNull("fc", s.finalContent, String::class.java).bind("t", s.tenantId).bind("id", s.id)
            .bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else s.copy(version = expectedVersion + 1)
    }

    private fun toSuggestion(r: Readable) = AiSuggestion(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("run_id"), AiFeature.valueOf(r.string("feature")), r.string("subject_type"), r.uuid("subject_id"),
        r.string("input_sha256"), r.string("content"), SuggestionStatus.valueOf(r.string("status")), r.uuid("requested_by"), r.uuidOrNull("reviewed_by"),
        r.get("reviewed_at", OffsetDateTime::class.java)?.toInstant(), r.stringOrNull("review_note"), r.stringOrNull("final_content"), r.long("version"),
        r.instant("created_at"),
    )
}
