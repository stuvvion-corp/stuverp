// Contratos de /api/v1/hr (stuverp: application/rest/hr + core/model/hr). Fechas ISO como string; montos BigDecimal
// llegan como número o texto según el serializador: se tratan como `number | string` y se formatean con lib/format.
export type Amount = number | string;

export type HrAccess = { userId: string; tenantId: string; owner: boolean; roles: string[]; permissions: string[] };

export type EmployeeStatus = 'ACTIVE' | 'SUSPENDED' | 'TERMINATED';
export type Employee = {
  id: string; idType: 'CEDULA' | 'PASSPORT'; idNumber: string; firstName: string; lastName: string;
  email?: string | null; personalEmail?: string | null; phone?: string | null; address?: string | null;
  birthDate?: string | null; nationality?: string | null; hireDate: string; status: EmployeeStatus;
  positionId?: string | null; orgUnitId?: string | null; managerId?: string | null;
  /** null sin COMPENSATION_READ. */
  baseSalary?: Amount | null; version: number;
};

export type OrgUnitType = 'COMPANY' | 'BRANCH' | 'ESTABLISHMENT' | 'DEPARTMENT' | 'AREA' | 'UNIT';
export type OrgUnit = { id: string; parentId?: string | null; type: OrgUnitType; code: string; name: string; description?: string | null; active: boolean; version: number };
export type CostCenter = { id: string; code: string; name: string; description?: string | null; active: boolean; version: number };
export type Position = {
  id: string; orgUnitId: string; code: string; title: string; description?: string | null; headcount: number;
  salaryMin?: Amount | null; salaryMax?: Amount | null; active: boolean; version: number;
};

export type LeaveType = {
  id: string; code: string; name: string; unit: 'DAYS' | 'HOURS'; countMode: 'CALENDAR' | 'WORKING';
  paid: boolean; deductsVacation: boolean; requiresDocument: boolean; active: boolean; version: number;
};
export type LeaveStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED';
export type LeaveRequest = {
  id: string; employeeId: string; leaveTypeId: string; startDate: string; endDate: string;
  startTime?: string | null; endTime?: string | null; quantity: Amount; unit: 'DAYS' | 'HOURS';
  status: LeaveStatus; reason?: string | null; decisionComment?: string | null; version: number; createdAt?: string;
};
export type VacationBalance = {
  employeeId: string; asOf: string; completedServiceYears: number; earned: Amount; adjustments: Amount;
  taken: Amount; pending: Amount; available: Amount; nextAccrualOn: string; nextAccrualDays?: number | null;
};

export type Punch = { id: string; employeeId: string; at: string; type: 'IN' | 'OUT'; source: string; voided: boolean };
export type DailyAttendance = {
  date: string; status: string; scheduledMinutes: number; holiday?: string | null; leaves: string[];
  firstIn?: string | null; lastOut?: string | null; workedMinutes: number; lateMinutes: number;
  earlyLeaveMinutes: number; extraMinutes: number; anomalies: string[];
};

export type PayrollRun = {
  id: string; period: string; status: 'DRAFT' | 'CALCULATED' | 'APPROVED'; employees: number;
  totalGross: Amount; totalNet: Amount; totalEmployer: Amount; calculatedAt?: string | null; approvedAt?: string | null; version: number;
};
export type PayrollEntry = { code: string; kind: 'EARNING' | 'DEDUCTION' | 'EMPLOYER' | 'PROVISION'; amount: Amount; quantity?: Amount | null };
export type PayrollLine = {
  id: string; runId: string; employeeId: string; daysPaid: Amount; gross: Amount; deductions: Amount; net: Amount;
  employerCost: Amount; entries: PayrollEntry[]; warnings: string[];
};
export type Payslip = { period: string; runId: string; line: PayrollLine };
