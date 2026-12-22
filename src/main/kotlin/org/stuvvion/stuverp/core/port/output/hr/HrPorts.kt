package org.stuvvion.stuverp.core.port.output.hr

import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.org.CostCenter
import org.stuvvion.stuverp.core.model.hr.org.OrgUnit
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.model.hr.attendance.EmployeeSchedule
import org.stuvvion.stuverp.core.model.hr.attendance.Holiday
import org.stuvvion.stuverp.core.model.hr.attendance.Punch
import org.stuvvion.stuverp.core.model.hr.attendance.WorkSchedule
import org.stuvvion.stuverp.core.model.hr.employee.BankAccount
import org.stuvvion.stuverp.core.model.hr.employee.DocumentVersion
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeDocument
import org.stuvvion.stuverp.core.model.hr.employee.Certification
import org.stuvvion.stuverp.core.model.hr.employee.Competency
import org.stuvvion.stuverp.core.model.hr.employee.CompetencyMatch
import org.stuvvion.stuverp.core.model.hr.employee.WorkExperience
import org.stuvvion.stuverp.core.model.hr.employee.Education
import org.stuvvion.stuverp.core.model.hr.employee.EmergencyContact
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeAssignment
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeFilter
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.model.hr.contract.*
import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.model.hr.performance.*
import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.model.hr.ai.*
import org.stuvvion.stuverp.core.model.hr.onboarding.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Identidad de la petición en curso (token validado de Management). */
interface CurrentPrincipalPort {
    suspend fun current(): AuthenticatedPrincipal
}

/** Unidad de trabajo transaccional: el cambio y su auditoría se confirman o revierten juntos. */
interface HrUnitOfWork {
    suspend fun <T> inTransaction(block: suspend () -> T): T
}

interface HrRoleGrantPort {
    suspend fun rolesOf(tenantId: UUID, userId: UUID): Set<HrRole>
    suspend fun list(tenantId: UUID): List<HrRoleGrant>
    /** @return false si ya existía. */
    suspend fun grant(grant: HrRoleGrant): Boolean
    /** @return false si no existía. */
    suspend fun revoke(tenantId: UUID, userId: UUID, role: HrRole): Boolean
}

interface HrAuditPort {
    suspend fun record(event: HrAuditEvent)
    suspend fun find(tenantId: UUID, entityType: String?, entityId: UUID?, from: Instant?, to: Instant?, limit: Int): List<HrAuditEvent>
}

interface OrgStructureRepositoryPort {
    suspend fun findUnit(tenantId: UUID, id: UUID): OrgUnit?
    suspend fun listUnits(tenantId: UUID, includeInactive: Boolean): List<OrgUnit>
    suspend fun unitCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun countActiveChildren(tenantId: UUID, unitId: UUID): Int
    suspend fun insertUnit(unit: OrgUnit)
    /** Actualiza si `version` coincide con [expectedVersion]; devuelve la fila nueva o null si hubo conflicto. */
    suspend fun updateUnit(unit: OrgUnit, expectedVersion: Long): OrgUnit?

    suspend fun findCostCenter(tenantId: UUID, id: UUID): CostCenter?
    suspend fun listCostCenters(tenantId: UUID, includeInactive: Boolean): List<CostCenter>
    suspend fun costCenterCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun countActiveUnitsUsingCostCenter(tenantId: UUID, costCenterId: UUID): Int
    suspend fun insertCostCenter(costCenter: CostCenter)
    suspend fun updateCostCenter(costCenter: CostCenter, expectedVersion: Long): CostCenter?

    suspend fun findPosition(tenantId: UUID, id: UUID): Position?
    suspend fun listPositions(tenantId: UUID, orgUnitId: UUID?, includeInactive: Boolean): List<Position>
    suspend fun positionCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun countActivePositionsInUnit(tenantId: UUID, unitId: UUID): Int
    suspend fun countActiveSubordinatePositions(tenantId: UUID, positionId: UUID): Int
    suspend fun insertPosition(position: Position)
    suspend fun updatePosition(position: Position, expectedVersion: Long): Position?
}

/** Consulta mínima del expediente usada por otros submódulos (p. ej. responsable de área). */
interface HrEmployeeLookupPort {
    suspend fun exists(tenantId: UUID, employeeId: UUID): Boolean
    /** Colaboradores no desvinculados (ACTIVE o SUSPENDED) en una unidad o cargo. */
    suspend fun countCurrentInUnit(tenantId: UUID, unitId: UUID): Int
    suspend fun countCurrentInPosition(tenantId: UUID, positionId: UUID): Int
}

interface EmployeeFileRepositoryPort {
    suspend fun find(tenantId: UUID, id: UUID): EmployeeRecord?
    suspend fun list(tenantId: UUID, filter: EmployeeFilter): List<EmployeeRecord>
    suspend fun idNumberExists(tenantId: UUID, idNumber: String, excludeId: UUID?): Boolean
    suspend fun insert(employee: EmployeeRecord)
    /** Bloqueo optimista; null si la versión no coincide. */
    suspend fun update(employee: EmployeeRecord, expectedVersion: Long): EmployeeRecord?

    suspend fun currentAssignment(tenantId: UUID, employeeId: UUID): EmployeeAssignment?
    suspend fun assignments(tenantId: UUID, employeeId: UUID): List<EmployeeAssignment>
    suspend fun insertAssignment(assignment: EmployeeAssignment)
    suspend fun closeAssignment(tenantId: UUID, assignmentId: UUID, effectiveTo: LocalDate)

    suspend fun contacts(tenantId: UUID, employeeId: UUID): List<EmergencyContact>
    suspend fun insertContact(contact: EmergencyContact)
    suspend fun deleteContact(tenantId: UUID, employeeId: UUID, contactId: UUID): EmergencyContact?

    /** Vínculo con el usuario de Management (autoservicio). */
    suspend fun findIdByUser(tenantId: UUID, userId: UUID): UUID?
    suspend fun userOf(tenantId: UUID, employeeId: UUID): UUID?
    suspend fun setUser(tenantId: UUID, employeeId: UUID, userId: UUID?)
}

interface EmployeeProfileRepositoryPort {
    suspend fun education(tenantId: UUID, employeeId: UUID): List<Education>
    suspend fun insertEducation(e: Education)
    suspend fun deleteEducation(tenantId: UUID, employeeId: UUID, id: UUID): Education?

    suspend fun certifications(tenantId: UUID, employeeId: UUID): List<Certification>
    /** Certificaciones que vencen hasta [until] (incluidas las ya vencidas), de colaboradores no desvinculados. */
    suspend fun certificationsExpiringBy(tenantId: UUID, until: LocalDate): List<Certification>
    suspend fun insertCertification(c: Certification)
    suspend fun deleteCertification(tenantId: UUID, employeeId: UUID, id: UUID): Certification?

    suspend fun bankAccounts(tenantId: UUID, employeeId: UUID): List<BankAccount>
    suspend fun activeBankAccount(tenantId: UUID, employeeId: UUID): BankAccount?
    suspend fun insertBankAccount(a: BankAccount)
    suspend fun deactivateBankAccount(tenantId: UUID, id: UUID, at: Instant)

    suspend fun competencies(tenantId: UUID, employeeId: UUID): List<Competency>
    suspend fun insertCompetency(c: Competency)
    suspend fun deleteCompetency(tenantId: UUID, employeeId: UUID, id: UUID): Competency?
    /** Última valoración por (colaborador, competencia) con nivel ≥ [minLevel], de colaboradores no desvinculados. */
    suspend fun findByCompetency(tenantId: UUID, name: String, minLevel: Int): List<CompetencyMatch>

    suspend fun experience(tenantId: UUID, employeeId: UUID): List<WorkExperience>
    suspend fun insertExperience(e: WorkExperience)
    suspend fun deleteExperience(tenantId: UUID, employeeId: UUID, id: UUID): WorkExperience?
}

/** Cifrado de campos sensibles con autenticación (AEAD). [context] se liga al texto cifrado: no se puede mover a otro registro. */
interface FieldCipherPort {
    fun encrypt(plain: String, context: String): String
    fun decrypt(cipherText: String, context: String): String
}

interface EmployeeDocumentRepositoryPort {
    suspend fun find(tenantId: UUID, employeeId: UUID, documentId: UUID): EmployeeDocument?
    suspend fun list(tenantId: UUID, employeeId: UUID, includeArchived: Boolean): List<EmployeeDocument>
    suspend fun insert(document: EmployeeDocument)
    /** Avanza la versión vigente si coincide con [expectedVersion]; false en conflicto. */
    suspend fun advanceVersion(tenantId: UUID, documentId: UUID, expectedVersion: Int, at: Instant): Boolean
    suspend fun setArchived(tenantId: UUID, documentId: UUID, archived: Boolean, at: Instant)
    suspend fun versions(tenantId: UUID, documentId: UUID): List<DocumentVersion>
    suspend fun version(tenantId: UUID, documentId: UUID, version: Int): DocumentVersion?
    suspend fun insertVersion(version: DocumentVersion)
}

/** Almacén de objetos (S3 o compatible). Las claves las genera el servicio; nunca vienen del cliente. */
interface DocumentStoragePort {
    suspend fun put(key: String, contentType: String, bytes: ByteArray, sha256Hex: String)
    suspend fun get(key: String): ByteArray
    suspend fun delete(key: String)
}

interface HrAttendanceRepositoryPort {
    suspend fun findSchedule(tenantId: UUID, id: UUID): WorkSchedule?
    suspend fun listSchedules(tenantId: UUID, includeInactive: Boolean): List<WorkSchedule>
    suspend fun scheduleCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun insertSchedule(s: WorkSchedule)
    /** Reemplaza los días; bloqueo optimista. */
    suspend fun updateSchedule(s: WorkSchedule, expectedVersion: Long): WorkSchedule?
    suspend fun countOpenAssignments(tenantId: UUID, scheduleId: UUID): Int

    suspend fun employeeSchedules(tenantId: UUID, employeeId: UUID): List<EmployeeSchedule>
    suspend fun insertEmployeeSchedule(a: EmployeeSchedule)
    suspend fun closeEmployeeSchedule(tenantId: UUID, id: UUID, effectiveTo: LocalDate)

    suspend fun holidays(tenantId: UUID, from: LocalDate, to: LocalDate): List<Holiday>
    suspend fun insertHoliday(h: Holiday)
    suspend fun deleteHoliday(tenantId: UUID, id: UUID): Holiday?

    suspend fun punches(tenantId: UUID, employeeId: UUID, from: Instant, to: Instant): List<Punch>
    suspend fun lastPunch(tenantId: UUID, employeeId: UUID): Punch?
    suspend fun findPunch(tenantId: UUID, id: UUID): Punch?
    /** false si ya existía (idempotencia por external_id). */
    suspend fun insertPunch(p: Punch): Boolean
    suspend fun voidPunch(tenantId: UUID, id: UUID, reason: String): Boolean
}

interface HrLeaveRepositoryPort {
    suspend fun findType(tenantId: UUID, id: UUID): LeaveType?
    suspend fun listTypes(tenantId: UUID, includeInactive: Boolean): List<LeaveType>
    suspend fun typeCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun insertType(t: LeaveType)
    suspend fun updateType(t: LeaveType, expectedVersion: Long): LeaveType?

    suspend fun policies(tenantId: UUID): List<VacationPolicy>
    suspend fun insertPolicy(p: VacationPolicy)

    suspend fun adjustments(tenantId: UUID, employeeId: UUID): List<LeaveAdjustment>
    suspend fun insertAdjustment(a: LeaveAdjustment)

    suspend fun findRequest(tenantId: UUID, id: UUID): LeaveRequest?
    suspend fun insertRequest(r: LeaveRequest)
    /** Bloqueo optimista; null en conflicto. */
    suspend fun updateRequest(r: LeaveRequest, expectedVersion: Long): LeaveRequest?
    suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID, from: LocalDate?, to: LocalDate?): List<LeaveRequest>
    /** Solicitudes PENDING/APPROVED del colaborador que se cruzan con el rango (para detectar solapes). */
    suspend fun activeOverlapping(tenantId: UUID, employeeId: UUID, from: LocalDate, to: LocalDate, excludeId: UUID?): List<LeaveRequest>
    /** Suma de cantidades que descuentan vacaciones, por estado. */
    suspend fun vacationDays(tenantId: UUID, employeeId: UUID, status: LeaveStatus): BigDecimal
    /** PENDING del tenant; si [managerEmployeeId] no es null, solo de sus reportes directos. */
    suspend fun pendingRequests(tenantId: UUID, managerEmployeeId: UUID?): List<LeaveRequest>
}

interface HrPayrollRepositoryPort {
    suspend fun parameters(tenantId: UUID): List<PayrollParameter>
    suspend fun insertParameter(p: PayrollParameter)

    suspend fun taxBrackets(tenantId: UUID, year: Int): List<TaxBracket>
    suspend fun replaceTaxBrackets(tenantId: UUID, year: Int, brackets: List<TaxBracket>)

    suspend fun settings(tenantId: UUID, employeeId: UUID): EmployeePayrollSettings?
    suspend fun allSettings(tenantId: UUID): List<EmployeePayrollSettings>
    /** Inserta (expectedVersion null) o actualiza con bloqueo optimista; false en conflicto. */
    suspend fun saveSettings(s: EmployeePayrollSettings, expectedVersion: Long?): Boolean

    suspend fun items(tenantId: UUID, period: LocalDate, employeeId: UUID?): List<PayrollItem>
    suspend fun insertItem(i: PayrollItem)
    suspend fun deleteItem(tenantId: UUID, id: UUID): PayrollItem?
    suspend fun findItem(tenantId: UUID, id: UUID): PayrollItem?

    suspend fun findRun(tenantId: UUID, id: UUID): PayrollRun?
    suspend fun findRunByPeriod(tenantId: UUID, period: LocalDate): PayrollRun?
    suspend fun runs(tenantId: UUID, year: Int): List<PayrollRun>
    suspend fun insertRun(r: PayrollRun)
    suspend fun updateRun(r: PayrollRun, expectedVersion: Long): PayrollRun?
    suspend fun replaceLines(tenantId: UUID, runId: UUID, lines: List<PayrollLine>)
    suspend fun lines(tenantId: UUID, runId: UUID): List<PayrollLine>
    /** Líneas del colaborador en roles aprobados, más reciente primero. */
    suspend fun approvedLines(tenantId: UUID, employeeId: UUID): List<Pair<PayrollRun, PayrollLine>>
}

interface HrOffboardingRepositoryPort {
    suspend fun findType(tenantId: UUID, id: UUID): SeparationType?
    suspend fun listTypes(tenantId: UUID, includeInactive: Boolean): List<SeparationType>
    suspend fun typeCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun insertType(t: SeparationType)
    suspend fun updateType(t: SeparationType, expectedVersion: Long): SeparationType?

    suspend fun find(tenantId: UUID, id: UUID): Separation?
    suspend fun findOpen(tenantId: UUID, employeeId: UUID): Separation?
    suspend fun insert(s: Separation)
    suspend fun update(s: Separation, expectedVersion: Long): Separation?
    suspend fun list(tenantId: UUID, status: SeparationStatus?): List<Separation>
    suspend fun byEmployee(tenantId: UUID, employeeId: UUID): List<Separation>
    suspend fun closedBetween(tenantId: UUID, from: LocalDate, to: LocalDate): List<Separation>

    suspend fun tasks(tenantId: UUID, separationId: UUID): List<SeparationTask>
    suspend fun insertTask(t: SeparationTask)
    suspend fun updateTask(t: SeparationTask, expectedVersion: Long): SeparationTask?

    suspend fun adjustments(tenantId: UUID, separationId: UUID): List<SeparationAdjustment>
    suspend fun insertAdjustment(a: SeparationAdjustment)
    suspend fun deleteAdjustment(tenantId: UUID, separationId: UUID, id: UUID): SeparationAdjustment?

    suspend fun settlement(tenantId: UUID, separationId: UUID): Settlement?
    /** Inserta (expectedVersion null) o reemplaza con bloqueo optimista; false en conflicto. */
    suspend fun saveSettlement(s: Settlement, expectedVersion: Long?): Boolean
}

interface HrContractRepositoryPort {
    suspend fun findTemplate(tenantId: UUID, id: UUID): DocumentTemplate?
    suspend fun latestTemplate(tenantId: UUID, code: String): DocumentTemplate?
    suspend fun listTemplates(tenantId: UUID, includeInactive: Boolean): List<DocumentTemplate>
    suspend fun insertTemplate(t: DocumentTemplate)
    suspend fun setTemplateActive(tenantId: UUID, code: String, active: Boolean): Int

    suspend fun findContract(tenantId: UUID, id: UUID): Contract?
    suspend fun contractsByEmployee(tenantId: UUID, employeeId: UUID): List<Contract>
    suspend fun contractsEndingBetween(tenantId: UUID, from: LocalDate, to: LocalDate): List<Contract>
    suspend fun insertContract(c: Contract)
    suspend fun updateContract(c: Contract, expectedVersion: Long): Contract?

    suspend fun findRequest(tenantId: UUID, id: UUID): SignatureRequest?
    suspend fun openRequestForDocument(tenantId: UUID, documentId: UUID): SignatureRequest?
    suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID): List<SignatureRequest>
    suspend fun insertRequest(r: SignatureRequest)
    suspend fun updateRequest(r: SignatureRequest, expectedVersion: Long): SignatureRequest?
    suspend fun signers(tenantId: UUID, requestId: UUID): List<Signer>
    suspend fun insertSigner(s: Signer)
    suspend fun updateSigner(s: Signer)
}

/** Convierte XHTML en PDF sin cargar recursos externos. */
interface PdfRendererPort {
    fun render(xhtml: String): ByteArray
}

/** Verificación criptográfica de firmas PDF (PAdES/CMS) contra las CA de confianza configuradas. */
interface PdfSignatureVerifierPort {
    fun verify(pdf: ByteArray): PdfVerification
}

interface HrRecruitmentRepositoryPort {
    suspend fun findRequisition(tenantId: UUID, id: UUID): JobRequisition?
    suspend fun listRequisitions(tenantId: UUID, status: RequisitionStatus?): List<JobRequisition>
    suspend fun insertRequisition(r: JobRequisition)
    suspend fun updateRequisition(r: JobRequisition, expectedVersion: Long): JobRequisition?
    suspend fun openingsCommitted(tenantId: UUID, requisitionId: UUID): Int

    suspend fun findVacancy(tenantId: UUID, id: UUID): Vacancy?
    suspend fun listVacancies(tenantId: UUID, status: VacancyStatus?): List<Vacancy>
    suspend fun insertVacancy(v: Vacancy)
    suspend fun updateVacancy(v: Vacancy, expectedVersion: Long): Vacancy?

    suspend fun stages(tenantId: UUID): List<PipelineStage>
    suspend fun insertStage(s: PipelineStage)
    suspend fun updateStage(s: PipelineStage)

    suspend fun findCandidate(tenantId: UUID, id: UUID): Candidate?
    suspend fun searchCandidates(tenantId: UUID, text: String?, limit: Int, offset: Int): List<Candidate>
    suspend fun candidateByIdNumber(tenantId: UUID, idNumber: String): Candidate?
    suspend fun candidatesExpiredBy(tenantId: UUID, date: java.time.LocalDate): List<Candidate>
    suspend fun insertCandidate(c: Candidate)
    suspend fun updateCandidate(c: Candidate, expectedVersion: Long): Candidate?
    suspend fun candidateDocuments(tenantId: UUID, candidateId: UUID): List<CandidateDocument>
    suspend fun insertCandidateDocument(d: CandidateDocument)
    suspend fun deleteCandidateDocuments(tenantId: UUID, candidateId: UUID): Int

    suspend fun findApplication(tenantId: UUID, id: UUID): JobApplication?
    suspend fun applicationsByVacancy(tenantId: UUID, vacancyId: UUID): List<JobApplication>
    suspend fun applicationsByCandidate(tenantId: UUID, candidateId: UUID): List<JobApplication>
    suspend fun insertApplication(a: JobApplication)
    suspend fun updateApplication(a: JobApplication, expectedVersion: Long): JobApplication?
    suspend fun events(tenantId: UUID, applicationId: UUID): List<ApplicationEvent>
    suspend fun insertEvent(e: ApplicationEvent)

    suspend fun evaluations(tenantId: UUID, applicationId: UUID): List<Evaluation>
    suspend fun insertEvaluation(e: Evaluation)

    suspend fun findOffer(tenantId: UUID, id: UUID): JobOffer?
    suspend fun offersByApplication(tenantId: UUID, applicationId: UUID): List<JobOffer>
    suspend fun insertOffer(o: JobOffer)
    suspend fun updateOffer(o: JobOffer, expectedVersion: Long): JobOffer?
}

interface HrPerformanceRepositoryPort {
    suspend fun findCycle(tenantId: UUID, id: UUID): ReviewCycle?
    suspend fun listCycles(tenantId: UUID): List<ReviewCycle>
    suspend fun insertCycle(c: ReviewCycle)
    suspend fun updateCycle(c: ReviewCycle, expectedVersion: Long): ReviewCycle?

    suspend fun findKpi(tenantId: UUID, id: UUID): Kpi?
    suspend fun kpisByPosition(tenantId: UUID, positionId: UUID, includeInactive: Boolean): List<Kpi>
    suspend fun kpiCodeExists(tenantId: UUID, positionId: UUID, code: String): Boolean
    suspend fun insertKpi(k: Kpi)
    suspend fun setKpiActive(tenantId: UUID, id: UUID, active: Boolean)

    suspend fun findGoal(tenantId: UUID, id: UUID): Goal?
    suspend fun goalsByEmployee(tenantId: UUID, cycleId: UUID, employeeId: UUID): List<Goal>
    suspend fun goalsByUnit(tenantId: UUID, cycleId: UUID, orgUnitId: UUID): List<Goal>
    suspend fun insertGoal(g: Goal)
    suspend fun updateGoal(g: Goal, expectedVersion: Long): Goal?

    suspend fun findReview(tenantId: UUID, id: UUID): PerformanceReview?
    suspend fun findReview(tenantId: UUID, cycleId: UUID, employeeId: UUID): PerformanceReview?
    suspend fun reviewsByCycle(tenantId: UUID, cycleId: UUID): List<PerformanceReview>
    suspend fun reviewsByEmployee(tenantId: UUID, employeeId: UUID): List<PerformanceReview>
    suspend fun insertReview(r: PerformanceReview)
    suspend fun updateReview(r: PerformanceReview, expectedVersion: Long): PerformanceReview?

    suspend fun findResponse(tenantId: UUID, id: UUID): ReviewResponse?
    suspend fun responsesByReview(tenantId: UUID, reviewId: UUID): List<ReviewResponse>
    suspend fun pendingByReviewer(tenantId: UUID, reviewerId: UUID): List<ReviewResponse>
    suspend fun insertResponse(r: ReviewResponse)
    suspend fun updateResponse(r: ReviewResponse)

    suspend fun findPlan(tenantId: UUID, id: UUID): ImprovementPlan?
    suspend fun plansByEmployee(tenantId: UUID, employeeId: UUID): List<ImprovementPlan>
    suspend fun insertPlan(p: ImprovementPlan)
    suspend fun updatePlan(p: ImprovementPlan, expectedVersion: Long): ImprovementPlan?
    suspend fun actions(tenantId: UUID, planId: UUID): List<ImprovementAction>
    suspend fun insertAction(a: ImprovementAction)
    suspend fun updateAction(a: ImprovementAction)
}

interface HrDevelopmentRepositoryPort {
    suspend fun requirements(tenantId: UUID, positionId: UUID): List<PositionRequirement>
    suspend fun replaceRequirements(tenantId: UUID, positionId: UUID, requirements: List<PositionRequirement>)

    suspend fun findCourse(tenantId: UUID, id: UUID): TrainingCourse?
    suspend fun listCourses(tenantId: UUID, includeInactive: Boolean): List<TrainingCourse>
    suspend fun courseCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun insertCourse(c: TrainingCourse)
    suspend fun updateCourse(c: TrainingCourse, expectedVersion: Long): TrainingCourse?

    suspend fun findSession(tenantId: UUID, id: UUID): TrainingSession?
    suspend fun sessions(tenantId: UUID, courseId: UUID?, status: SessionStatus?): List<TrainingSession>
    suspend fun insertSession(s: TrainingSession)
    suspend fun updateSession(s: TrainingSession, expectedVersion: Long): TrainingSession?

    suspend fun findEnrollment(tenantId: UUID, id: UUID): TrainingEnrollment?
    suspend fun enrollmentsBySession(tenantId: UUID, sessionId: UUID): List<TrainingEnrollment>
    suspend fun enrollmentsByEmployee(tenantId: UUID, employeeId: UUID): List<TrainingEnrollment>
    suspend fun pendingEnrollments(tenantId: UUID): List<TrainingEnrollment>
    suspend fun insertEnrollment(e: TrainingEnrollment)
    suspend fun updateEnrollment(e: TrainingEnrollment, expectedVersion: Long): TrainingEnrollment?
    /** Horas aprobadas por colaborador en sesiones que terminan en el rango. */
    suspend fun trainingHours(tenantId: UUID, from: LocalDate, to: LocalDate): Map<UUID, BigDecimal>

    suspend fun findPath(tenantId: UUID, id: UUID): CareerPath?
    suspend fun listPaths(tenantId: UUID, includeInactive: Boolean): List<CareerPath>
    suspend fun insertPath(p: CareerPath)
    suspend fun updatePath(p: CareerPath, expectedVersion: Long): CareerPath?

    suspend fun findCareerPlan(tenantId: UUID, id: UUID): CareerPlan?
    suspend fun careerPlansByEmployee(tenantId: UUID, employeeId: UUID): List<CareerPlan>
    suspend fun insertCareerPlan(p: CareerPlan)
    suspend fun updateCareerPlan(p: CareerPlan, expectedVersion: Long): CareerPlan?

    suspend fun findSuccession(tenantId: UUID, id: UUID): SuccessionPlan?
    suspend fun listSuccession(tenantId: UUID, status: SuccessionStatus?): List<SuccessionPlan>
    suspend fun activeSuccessionFor(tenantId: UUID, positionId: UUID): SuccessionPlan?
    suspend fun insertSuccession(p: SuccessionPlan)
    suspend fun updateSuccession(p: SuccessionPlan, expectedVersion: Long): SuccessionPlan?
    suspend fun candidates(tenantId: UUID, planId: UUID): List<SuccessionCandidate>
    suspend fun insertCandidate(c: SuccessionCandidate)
    suspend fun updateCandidate(c: SuccessionCandidate)
}

interface HrRelationsRepositoryPort {
    suspend fun findPublication(tenantId: UUID, id: UUID): Publication?
    suspend fun publications(tenantId: UUID, type: PublicationType?, status: PublicationStatus?): List<Publication>
    suspend fun publicationsByCode(tenantId: UUID, code: String): List<Publication>
    suspend fun insertPublication(p: Publication)
    suspend fun updatePublication(p: Publication, expectedVersion: Long): Publication?
    /** @return false si ya existía. */
    suspend fun acknowledge(tenantId: UUID, a: Acknowledgement): Boolean
    suspend fun acknowledgements(tenantId: UUID, publicationId: UUID): List<Acknowledgement>
    suspend fun acknowledgedBy(tenantId: UUID, employeeId: UUID): Set<UUID>
    /** Búsqueda de texto en publicaciones vigentes (PUBLISHED). */
    suspend fun searchPublished(tenantId: UUID, terms: List<String>, limit: Int): List<Publication>

    suspend fun findCommittee(tenantId: UUID, id: UUID): Committee?
    suspend fun committees(tenantId: UUID, includeInactive: Boolean): List<Committee>
    suspend fun insertCommittee(c: Committee)
    suspend fun updateCommittee(c: Committee, expectedVersion: Long): Committee?
    suspend fun findMinutes(tenantId: UUID, id: UUID): MeetingMinutes?
    suspend fun minutes(tenantId: UUID, committeeId: UUID?): List<MeetingMinutes>
    suspend fun insertMinutes(m: MeetingMinutes)
    suspend fun updateMinutes(m: MeetingMinutes, expectedVersion: Long): MeetingMinutes?

    suspend fun findRequestType(tenantId: UUID, id: UUID): RequestType?
    suspend fun requestTypes(tenantId: UUID, includeInactive: Boolean): List<RequestType>
    suspend fun requestTypeCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun insertRequestType(t: RequestType)
    suspend fun updateRequestType(t: RequestType, expectedVersion: Long): RequestType?
    suspend fun findRequest(tenantId: UUID, id: UUID): InstitutionalRequest?
    suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID): List<InstitutionalRequest>
    suspend fun pendingRequests(tenantId: UUID): List<InstitutionalRequest>
    suspend fun insertRequest(r: InstitutionalRequest)
    suspend fun updateRequest(r: InstitutionalRequest, expectedVersion: Long): InstitutionalRequest?

    suspend fun findCase(tenantId: UUID, id: UUID): ConfidentialCase?
    suspend fun findCaseByTracking(tenantId: UUID, trackingCode: String): ConfidentialCase?
    suspend fun cases(tenantId: UUID, status: CaseStatus?): List<ConfidentialCase>
    suspend fun casesByReporter(tenantId: UUID, employeeId: UUID): List<ConfidentialCase>
    suspend fun insertCase(c: ConfidentialCase)
    suspend fun updateCase(c: ConfidentialCase, expectedVersion: Long): ConfidentialCase?
    suspend fun insertEntry(e: CaseEntry)
    suspend fun entries(tenantId: UUID, kind: CaseKind, caseId: UUID): List<CaseEntry>

    suspend fun findDisciplinary(tenantId: UUID, id: UUID): DisciplinaryCase?
    suspend fun disciplinary(tenantId: UUID, employeeId: UUID?, status: DisciplinaryStatus?): List<DisciplinaryCase>
    suspend fun insertDisciplinary(d: DisciplinaryCase)
    suspend fun updateDisciplinary(d: DisciplinaryCase, expectedVersion: Long): DisciplinaryCase?

    suspend fun findSurvey(tenantId: UUID, id: UUID): ClimateSurvey?
    suspend fun surveys(tenantId: UUID, status: SurveyStatus?): List<ClimateSurvey>
    suspend fun insertSurvey(s: ClimateSurvey)
    suspend fun updateSurvey(s: ClimateSurvey, expectedVersion: Long): ClimateSurvey?
    /** Registra la participación (sin vínculo con la respuesta). @return false si ya participó. */
    suspend fun markParticipation(tenantId: UUID, surveyId: UUID, employeeId: UUID): Boolean
    suspend fun participated(tenantId: UUID, surveyId: UUID, employeeId: UUID): Boolean
    suspend fun participationCount(tenantId: UUID, surveyId: UUID): Int
    suspend fun insertAnswers(a: SurveyAnswerSet)
    suspend fun answers(tenantId: UUID, surveyId: UUID): List<SurveyAnswerSet>

    suspend fun insertRecognition(r: Recognition)
    suspend fun recognitions(tenantId: UUID, employeeId: UUID?, publicOnly: Boolean, limit: Int): List<Recognition>

    suspend fun findEvent(tenantId: UUID, id: UUID): InstitutionalEvent?
    suspend fun events(tenantId: UUID, from: Instant, to: Instant): List<InstitutionalEvent>
    suspend fun insertEvent(e: InstitutionalEvent)
    suspend fun updateEvent(e: InstitutionalEvent, expectedVersion: Long): InstitutionalEvent?
    /** @return false si ya estaba inscrito. */
    suspend fun register(tenantId: UUID, eventId: UUID, employeeId: UUID, at: Instant): Boolean
    suspend fun unregister(tenantId: UUID, eventId: UUID, employeeId: UUID): Boolean
    suspend fun registrations(tenantId: UUID, eventId: UUID): List<UUID>
}

/** Solicitud a un modelo de lenguaje, independiente del proveedor. */
data class LlmRequest(val system: String, val user: String, val maxOutputTokens: Int, val model: String?)

data class LlmResult(val text: String, val model: String?, val inputTokens: Long, val outputTokens: Long)

/** Proveedor de IA (adaptador). Cambiar de proveedor o modelo no toca la lógica de negocio. */
interface LlmPort {
    val provider: String
    /** @throws Exception si el proveedor no está configurado o falla; el servicio lo registra y responde 503. */
    suspend fun complete(request: LlmRequest): LlmResult
}

/** Extrae texto plano de un documento (PDF con capa de texto). */
interface DocumentTextExtractorPort {
    fun extract(contentType: String, bytes: ByteArray, maxChars: Int): String
}

interface HrAiRepositoryPort {
    suspend fun policy(tenantId: UUID): AiTenantPolicy?
    suspend fun savePolicy(p: AiTenantPolicy, expectedVersion: Long?): AiTenantPolicy?
    suspend fun insertRun(r: AiRun)
    suspend fun usageSince(tenantId: UUID, userId: UUID?, since: Instant): AiUsage
    suspend fun usageByFeature(tenantId: UUID, since: Instant): Map<AiFeature, AiUsage>
    suspend fun runs(tenantId: UUID, since: Instant, limit: Int): List<AiRun>
    suspend fun insertSuggestion(s: AiSuggestion)
    suspend fun findSuggestion(tenantId: UUID, id: UUID): AiSuggestion?
    suspend fun pendingSuggestion(tenantId: UUID, feature: AiFeature, subjectId: UUID, inputSha256: String): AiSuggestion?
    suspend fun suggestions(tenantId: UUID, subjectType: String?, subjectId: UUID?, status: SuggestionStatus?): List<AiSuggestion>
    suspend fun updateSuggestion(s: AiSuggestion, expectedVersion: Long): AiSuggestion?
}

interface HrOnboardingRepositoryPort {
    suspend fun findTemplate(tenantId: UUID, id: UUID): OnboardingTemplate?
    suspend fun templates(tenantId: UUID, includeInactive: Boolean): List<OnboardingTemplate>
    suspend fun templateCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean
    suspend fun insertTemplate(t: OnboardingTemplate)
    suspend fun updateTemplate(t: OnboardingTemplate, expectedVersion: Long): OnboardingTemplate?

    suspend fun findPlan(tenantId: UUID, id: UUID): OnboardingPlan?
    suspend fun activePlan(tenantId: UUID, employeeId: UUID): OnboardingPlan?
    suspend fun plansByEmployee(tenantId: UUID, employeeId: UUID): List<OnboardingPlan>
    suspend fun plans(tenantId: UUID, status: OnboardingStatus?): List<OnboardingPlan>
    suspend fun insertPlan(p: OnboardingPlan)
    suspend fun updatePlan(p: OnboardingPlan, expectedVersion: Long): OnboardingPlan?

    suspend fun tasks(tenantId: UUID, planId: UUID): List<OnboardingTask>
    suspend fun insertTasks(tasks: List<OnboardingTask>)
    suspend fun updateTask(t: OnboardingTask, expectedVersion: Long): OnboardingTask?
    /** Tareas abiertas vencidas de planes activos. */
    suspend fun overdueTasks(tenantId: UUID, before: LocalDate): List<OnboardingTask>
}

/** Resuelve el tenant del portal público a partir del subdominio publicado (solo organizaciones activas). */
interface HrPortalTenantPort {
    suspend fun tenantIdBySubdomain(subdomain: String): UUID?
}
