import { useState, useEffect, useMemo } from 'react';
import {
  X,
  Calendar,
  Clock,
  MapPin,
  User,
  Check,
  CalendarCheck,
  ChevronLeft,
  ChevronRight,
  ArrowRight,
  Star,
  Building,
  Edit3,
  Stethoscope,
  FileText,
  Phone,
  Mail,
  ShieldCheck,
  Sparkles,
  AlertCircle,
  Award,
} from 'lucide-react';
import toast from 'react-hot-toast';
import { useAuth } from '../../hooks/useAuth';
import { getBranches } from '../../services/clinic.service';
import { getDentistsList } from '../../services/dentist.service';
import {
  APPOINTMENT_REASONS,
  REASON_TABS,
  getReasonCategoryLabel,
  getRecommendedSpecialties,
  isDentistRecommendedForReason,
} from '../../constants/appointmentReasons';
import {
  createAppointment,
  updateAppointment,
  checkDentistAppointmentSlot,
  getDentistAppointments,
  extractBookedTimesForDate,
  getDentistBookedTimesByDate,
  BOOKABLE_SLOT_TIMES,
} from '../../services/appointment.service';
import { getEmployeeAddressById, getEmployeesList } from '../../services/employee.service';
import {
  getTodayYMD,
  getCurrentTimeHM,
  isPastTimeSlot,
  formatShortDateVI,
  getSelectableTimeOptions,
} from '../../utils/dateUtils';
import { getCertificateTypeLabel } from '../../features/dentist/dentistHelpers';
import { SpecialtyBadge } from '../../features/dentist/DentistBadges';

export const getCategoryLabel = getReasonCategoryLabel;

export const getIconTypeByCategory = (category) => {
  switch (category) {
    case 'DAU_NHUC':
      return 'urgent';
    case 'SAU_RANG_NUOU':
      return 'caries';
    case 'RANG_KHON_CHAN_THUONG':
      return 'wisdom';
    case 'DINH_KY_THAM_MY':
      return 'checkup';
    case 'TAI_KHAM':
      return 'followup';
    default:
      return 'general';
  }
};

const SERVICE_TABS = REASON_TABS;
const KNOWN_REASON_CATEGORIES = [
  'DAU_NHUC',
  'SAU_RANG_NUOU',
  'RANG_KHON_CHAN_THUONG',
  'DINH_KY_THAM_MY',
  'TAI_KHAM',
];

const MORNING_SLOTS = ['08:00', '08:30', '09:00', '09:30', '10:00', '10:30', '11:00', '11:30'];
const AFTERNOON_SLOTS = ['13:30', '14:00', '14:30', '15:00', '15:30', '16:00', '16:30', '17:00'];
const EVENING_SLOTS = ['17:30', '18:00', '18:30', '19:00', '19:30', '20:00'];

const formatYMD = (d) => {
  if (!d) return '';
  const dateObj = typeof d === 'string' ? new Date(d) : d;
  if (isNaN(dateObj.getTime())) return '';
  const year = dateObj.getFullYear();
  const month = String(dateObj.getMonth() + 1).padStart(2, '0');
  const day = String(dateObj.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
};

export const formatVND = (num) => {
  if (num == null || isNaN(num)) return '0đ';
  return Number(num).toLocaleString('vi-VN') + 'đ';
};

const isValidUUID = (str) =>
  typeof str === 'string' &&
  /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(str);

// ===== Validate thông tin bệnh nhân =====
// Họ tên: chỉ chữ cái (kể cả tiếng Việt có dấu) và khoảng trắng
const NAME_REGEX = /^[\p{L}\p{M}]+(?:\s[\p{L}\p{M}]+)*$/u;
// SĐT Việt Nam: 10 số, bắt đầu bằng 0
const PHONE_REGEX = /^0\d{9}$/;
const EMAIL_REGEX = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}$/;

const normalizeName = (value) =>
  String(value || '')
    .normalize('NFC')
    .replace(/\s+/g, ' ')
    .trim();
const sanitizePhone = (value) => value.replace(/\D/g, '').slice(0, 10);

const validatePatientInfo = (info, { requireEmail }) => {
  const errors = {};
  const name = normalizeName(info.fullName);
  const phone = (info.phone || '').trim();
  const email = (info.email || '').trim();

  if (!name) errors.fullName = 'Vui lòng nhập họ và tên bệnh nhân.';
  else if (name.length < 2) errors.fullName = 'Họ và tên phải có ít nhất 2 ký tự.';
  else if (name.length > 100) errors.fullName = 'Họ và tên không được vượt quá 100 ký tự.';
  else if (!NAME_REGEX.test(name)) errors.fullName = 'Họ và tên không được chứa số hoặc ký tự đặc biệt.';

  if (!phone) errors.phone = 'Vui lòng nhập số điện thoại.';
  else if (!/^\d+$/.test(phone)) errors.phone = 'Số điện thoại chỉ được chứa chữ số.';
  else if (!PHONE_REGEX.test(phone)) errors.phone = 'Số điện thoại phải gồm 10 số và bắt đầu bằng 0.';

  if (requireEmail) {
    if (!email) errors.email = 'Vui lòng nhập email nhận lịch hẹn.';
    else if (!EMAIL_REGEX.test(email)) errors.email = 'Email không đúng định dạng (vd: ban@example.com).';
  }
  return errors;
};

const cleanDoctorTitle = (name) => {
  if (!name || name === 'Chưa có') return 'BS. Crown Dental';
  let clean = String(name).trim();
  clean = clean.replace(/^(BS\.?\s*)+(ThS|TS|PGS|GS)\.?\s*(BS\.?\s*)?/i, '$2. BS. ');
  clean = clean.replace(/^(BS\.?\s*)+/i, 'BS. ');
  clean = clean.replace(/^(ThS\.?\s*)+/i, 'ThS. ');
  clean = clean.replace(/^(TS\.?\s*)+/i, 'TS. ');
  if (!/^(BS|ThS|TS|PGS|GS)\.?\s+/i.test(clean)) {
    clean = `BS. ${clean}`;
  }
  return clean.replace(/\s+/g, ' ');
};

const DentalToothIcon = ({ className = 'w-8 h-8' }) => (
  <div className={`flex items-center justify-center rounded-lg bg-teal-50 border border-teal-600/20 p-1.5 text-teal-700 shadow-xs ${className}`}>
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" className="w-full h-full drop-shadow-xs">
      <path d="M12 2C8.5 2 7 4 7 7c0 2 1 4 1 6.5 0 2.5-.5 5 1 6.5 1 1 2 0 3-3 1 3 2 4 3 3 1.5-1.5 1-4 1-6.5 0-2.5 1-4.5 1-6.5 0-3-1.5-5-5-5z" />
      <path d="M9 7c1 1.5 2 1.5 3 0 1 1.5 2 1.5 3 0" />
    </svg>
  </div>
);

const DoctorAvatar = ({ src, name, className = 'h-10 w-10' }) => {
  const [imgError, setImgError] = useState(false);

  const initials = useMemo(() => {
    if (!name) return 'BS';
    const clean = name.replace(/^BS\.?\s*/i, '').replace(/^ThS\.?\s*/i, '').trim();
    const parts = clean.split(/\s+/);
    if (parts.length >= 2) {
      return (parts[parts.length - 2][0] + parts[parts.length - 1][0]).toUpperCase();
    }
    return clean.substring(0, 2).toUpperCase();
  }, [name]);

  if (!src || imgError) {
    return (
      <div className={`${className} rounded-full bg-teal-800 text-teal-100 border border-teal-700 flex items-center justify-center font-bold text-xs shrink-0 select-none shadow-xs`}>
        {initials}
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={name}
      onError={() => setImgError(true)}
      className={`${className} rounded-full object-cover border border-slate-200 shrink-0`}
    />
  );
};

const MAPPED_REASONS = APPOINTMENT_REASONS.map((r) => ({
  id: r.id,
  serviceCode: r.id,
  serviceName: r.reasonName,
  category: r.category || 'KHAM_DIEU_TRI',
  categoryLabel: getCategoryLabel(r.category),
  price: 0,
  discountedPrice: null,
  estimatedDuration: r.estimatedDuration || 30,
  description: r.description || 'Lý do khám và tư vấn điều trị',
  imageUrl: '',
  iconType: getIconTypeByCategory(r.category),
}));

const getDefaultTomorrowDate = () => {
  const tomorrow = new Date();
  tomorrow.setDate(tomorrow.getDate() + 1);
  return tomorrow;
};

const buildFormState = (targetData, isEditMode) => {
  if (!targetData) {
    const tomorrow = getDefaultTomorrowDate();
    return {
      activeTab: 'ALL',
      selectedService: MAPPED_REASONS[0] || null,
      isCustomReason: false,
      customReasonText: '',
      selectedDate: formatYMD(tomorrow),
      calendarMonth: new Date(tomorrow.getFullYear(), tomorrow.getMonth(), 1),
      selectedTime: '09:00',
      patientInfo: {
        fullName: '',
        phone: '',
        email: '',
        gender: 'Nam',
      },
      appointmentNotes: '',
    };
  }

  const rawName = targetData.patientName || targetData.fullName || targetData.name || '';
  const pName = rawName === 'Khách hàng Web' ? '' : String(rawName).trim();
  const rawPhone = targetData.phone || targetData.phoneNumber || '';
  const pPhone = rawPhone === 'Chưa có SĐT' ? '' : String(rawPhone).trim();
  const pGender =
    targetData.gender === 'Nữ' || targetData.gender === 'FEMALE'
      ? 'Nữ'
      : targetData.gender === 'Khác' || targetData.gender === 'OTHER'
        ? 'Khác'
        : 'Nam';

  const rawNoteFallback =
    targetData.note && targetData.note !== 'Không có ghi chú' ? targetData.note : '';
  const rawNotes = targetData.notes || targetData.description || rawNoteFallback || '';
  const cleanNotes = String(rawNotes).replace(/^\[ƯU TIÊN \/ CẤP CỨU\]\s*/, '').trim();

  const targetReason = String(
    targetData.service || targetData.reason || targetData.title || rawNoteFallback || ''
  ).trim();
  const foundService = targetReason
    ? MAPPED_REASONS.find((s) => s.serviceName.toLowerCase() === targetReason.toLowerCase())
    : null;

  let selectedService = MAPPED_REASONS[0] || null;
  let isCustomReason = false;
  let customReasonText = '';

  if (foundService) {
    selectedService = foundService;
  } else if (targetReason) {
    isCustomReason = true;
    customReasonText = targetReason;
    selectedService = {
      id: 'custom-reason',
      serviceName: targetReason,
      categoryLabel: 'Lý do khám',
      category: 'OTHER',
      price: 0,
      estimatedDuration: 45,
      description: targetReason,
    };
  }

  const todayStr = getTodayYMD();
  let dateStr = todayStr;
  const rawDate = targetData.appointmentDate || targetData.date;
  if (rawDate) {
    try {
      const raw = String(rawDate).trim().replace(' ', 'T');
      const dPart = raw.includes('T') ? raw.split('T')[0] : raw;
      if (/^\d{4}-\d{2}-\d{2}$/.test(dPart) && dPart >= todayStr) {
        dateStr = dPart;
      }
    } catch {
      // fallback to today
    }
  }
  const parts = dateStr.split('-');
  const calendarMonth =
    parts.length === 3
      ? new Date(Number(parts[0]), Number(parts[1]) - 1, 1)
      : new Date(new Date().getFullYear(), new Date().getMonth(), 1);

  let timeStr = '09:00';
  const rawTime = targetData.appointmentTime || targetData.time;
  if (rawTime) {
    try {
      const raw = String(rawTime).trim().replace(' ', 'T');
      const tPart = raw.includes('T') ? raw.split('T')[1] : raw;
      const tSplits = tPart.split(':');
      if (tSplits.length >= 2) {
        timeStr = `${tSplits[0].padStart(2, '0')}:${tSplits[1].padStart(2, '0')}`;
      }
    } catch {
      // fallback to 09:00
    }
  }

  return {
    activeTab: 'ALL',
    selectedService,
    isCustomReason,
    customReasonText,
    selectedDate: dateStr,
    calendarMonth,
    selectedTime: timeStr,
    patientInfo: {
      fullName: pName,
      phone: pPhone,
      email: isEditMode ? (targetData.email || '') : '',
      gender: pGender,
    },
    appointmentNotes: cleanNotes,
  };
};

const clinicDataCache = {
  key: null,
  branches: null,
  empBranchId: null,
  empBranchName: null,
  dentists: null,
};

const getBranchStorageKey = (userId) => (userId ? `emp_branch_detail_${userId}` : null);

const readCachedEmployeeBranch = (userId) => {
  const key = getBranchStorageKey(userId);
  if (!key) return null;
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    return parsed && parsed.branchName ? parsed : null;
  } catch {
    return null;
  }
};

const writeCachedEmployeeBranch = (userId, branch) => {
  const key = getBranchStorageKey(userId);
  if (!key || !branch?.branchName) return;
  try {
    localStorage.setItem(key, JSON.stringify(branch));
  } catch {
    // ignore storage quota errors
  }
};

const resolveDefaultBranch = (bList, { isEditMode, targetBranchId, empBranchId, empBranchName }) => {
  if (!Array.isArray(bList) || bList.length === 0) return null;
  let defaultBranch = bList[0] || null;
  if (isEditMode && targetBranchId) {
    const matched = bList.find(
      (b) => String(b.branchId || b.id).toLowerCase() === String(targetBranchId).toLowerCase()
    );
    if (matched) defaultBranch = matched;
  } else if (empBranchId) {
    const matched = bList.find(
      (b) => String(b.branchId || b.id).toLowerCase() === String(empBranchId).toLowerCase()
    );
    if (matched) defaultBranch = matched;
  } else if (empBranchName) {
    const matched = bList.find(
      (b) =>
        b.branchName &&
        (b.branchName.toLowerCase().includes(empBranchName.toLowerCase()) ||
          empBranchName.toLowerCase().includes(b.branchName.toLowerCase()))
    );
    if (matched) defaultBranch = matched;
  } else if (targetBranchId) {
    const matched = bList.find(
      (b) => String(b.branchId || b.id).toLowerCase() === String(targetBranchId).toLowerCase()
    );
    if (matched) defaultBranch = matched;
  }
  return defaultBranch;
};

const isSameBranch = (a, b) =>
  a === b ||
  (Boolean(a && b) &&
    String(a.branchId || a.id || '') === String(b.branchId || b.id || '') &&
    (a.branchName || '') === (b.branchName || '') &&
    (a.address || '') === (b.address || '') &&
    (a.image || '') === (b.image || ''));

export default function CreateAppointmentModal({
  isOpen,
  onClose,
  type = 'add',
  payload = null,
  initialData = null,
  onSuccess,
}) {
  if (!isOpen) return null;

  const targetData = payload || initialData;
  const targetKey = targetData
    ? [
        type,
        targetData.appointmentId || targetData.requestId || targetData.id || '',
        targetData.patientName || targetData.fullName || targetData.name || '',
        targetData.phone || targetData.phoneNumber || '',
        targetData.service || targetData.reason || targetData.note || '',
      ].join('|')
    : `${type}|new`;

  return (
    <CreateAppointmentModalContent
      key={targetKey}
      onClose={onClose}
      type={type}
      targetData={targetData}
      onSuccess={onSuccess}
    />
  );
}

function CreateAppointmentModalContent({
  onClose,
  type = 'add',
  targetData = null,
  onSuccess,
}) {
  const { user } = useAuth();
  const isEditMode = type === 'edit';

  const initialFormState = useMemo(
    () => buildFormState(targetData, isEditMode),
    [targetData, isEditMode]
  );

  const cacheKey = `${user?.id || ''}|${user?.employeeId || ''}`;
  const hasWarmCache = clinicDataCache.key === cacheKey && Array.isArray(clinicDataCache.branches);

  // Step state: 1 -> 4
  const [step, setStep] = useState(1);

  // Data lists
  const services = MAPPED_REASONS;
  const loadingServices = false;
  const [dentists, setDentists] = useState(() =>
    hasWarmCache && Array.isArray(clinicDataCache.dentists) ? clinicDataCache.dentists : []
  );
  const [bookedTimes, setBookedTimes] = useState([]);
  const [loadingSlots, setLoadingSlots] = useState(false);
  const [dentistAppointmentsMap, setDentistAppointmentsMap] = useState({});
  const [loadingDentistSchedules, setLoadingDentistSchedules] = useState(false);
  const [now, setNow] = useState(() => new Date());
  const [submitting, setSubmitting] = useState(false);

  // Cập nhật đồng hồ thực mỗi 30 giây để ẩn khung giờ đã qua khi đang mở form
  useEffect(() => {
    const timer = setInterval(() => {
      setNow(new Date());
    }, 30000);
    return () => clearInterval(timer);
  }, []);

  // Step 1: Dịch vụ / Lý do khám
  const [activeTab, setActiveTab] = useState(initialFormState.activeTab);
  const [selectedService, setSelectedService] = useState(initialFormState.selectedService);
  const [, setIsCustomReason] = useState(initialFormState.isCustomReason);
  const [customReasonText, setCustomReasonText] = useState(initialFormState.customReasonText);

  // Step 2: Chi nhánh & Bác sĩ
  const [selectedBranch, setSelectedBranch] = useState(() => {
    if (hasWarmCache) {
      const resolved = resolveDefaultBranch(clinicDataCache.branches, {
        isEditMode,
        targetBranchId: targetData?.branchId || null,
        empBranchId: clinicDataCache.empBranchId,
        empBranchName: clinicDataCache.empBranchName,
      });
      if (resolved) return resolved;
    }

    if (!isEditMode) {
      const storedBranch = readCachedEmployeeBranch(user?.id);
      if (storedBranch) return storedBranch;
    }

    const fallbackName =
      (isEditMode ? targetData?.branchName : null) ||
      user?.branchName ||
      (targetData?.branchName && targetData.branchName !== 'Chưa xác định chi nhánh'
        ? targetData.branchName
        : null);
    if (!fallbackName) return null;
    const fallbackId =
      (isEditMode ? targetData?.branchId : null) ||
      user?.branchId ||
      targetData?.branchId ||
      null;
    return {
      branchId: fallbackId,
      id: fallbackId,
      branchName: fallbackName,
      address: (isEditMode ? targetData?.branchAddress : '') || '',
      openHours: '08:00 - 20:00 (Thứ 2 - Chủ nhật)',
      image:
        'https://images.unsplash.com/photo-1629909613654-28e377c37b09?auto=format&fit=crop&w=400&q=80',
    };
  });
  const [selectedDentist, setSelectedDentist] = useState(() => {
    if (!hasWarmCache || !Array.isArray(clinicDataCache.dentists)) return null;
    const dId = targetData?.dentistId || null;
    const dName = targetData?.dentistName || null;
    const doc = targetData?.doctor || null;
    if (!dId && !dName && !doc) return null;
    return (
      clinicDataCache.dentists.find(
        (d) =>
          d.id === dId ||
          (dName && d.name.toLowerCase().includes(dName.toLowerCase())) ||
          (doc && d.name.toLowerCase().includes(doc.toLowerCase()))
      ) || null
    );
  });
  const [specialtyFilter, setSpecialtyFilter] = useState('ALL');
  const recommendedSpecialties = getRecommendedSpecialties(selectedService);

  // Step 3: Ngày & Giờ khám
  const [calendarMonth, setCalendarMonth] = useState(initialFormState.calendarMonth);
  const [selectedDate, setSelectedDate] = useState(initialFormState.selectedDate);
  const [selectedTime, setSelectedTime] = useState(initialFormState.selectedTime);

  // Step 4: Thông tin bệnh nhân & Xác nhận (Đã BỎ: dob, roomId, priority)
  const [patientInfo, setPatientInfo] = useState(initialFormState.patientInfo);
  const [patientTouched, setPatientTouched] = useState({ fullName: false, phone: false, email: false });
  const patientErrors = useMemo(
    () => validatePatientInfo(patientInfo, { requireEmail: !isEditMode }),
    [patientInfo, isEditMode]
  );
  const showFieldError = (field) => Boolean(patientTouched[field] && patientErrors[field]);
  const [appointmentNotes, setAppointmentNotes] = useState(initialFormState.appointmentNotes);

  // Employee được đổi lịch ở bất cứ thời điểm nào khi lịch chưa check-in và chưa bị hủy
  const editBlockReason = useMemo(() => {
    if (!isEditMode || !targetData) return '';
    const status = String(targetData?.rawStatus || targetData?.status || '').toUpperCase();
    if (status === 'CANCELLED' || status === 'REJECTED') {
      return 'Lịch hẹn đã bị hủy, không thể đổi lịch!';
    }
    if (
      targetData?.isCheck === true ||
      status === 'WAITING' ||
      status === 'CALLED' ||
      status === 'IN_PROGRESS' ||
      status === 'IN-PROGRESS' ||
      status === 'COMPLETED'
    ) {
      return 'Lịch hẹn đã check-in hoặc đang tiến hành khám, không thể đổi lịch!';
    }
    return '';
  }, [isEditMode, targetData]);

  const userId = user?.id || null;
  const userEmployeeId = user?.employeeId || null;
  const userBranchId = user?.branchId || null;
  const userBranchName = user?.branchName || null;
  const userEmail = user?.email || null;
  const userUsername = user?.username || null;
  const targetBranchId = targetData?.branchId || null;
  const targetDentistId = targetData?.dentistId || null;
  const targetDentistName = targetData?.dentistName || null;
  const targetDoctor = targetData?.doctor || null;

  // Load Clinic Reference Data (Branches, Employee Branch, Dentists) in parallel with cancellation guard
  useEffect(() => {
    let isCancelled = false;

    const loadEmployeeBranch = async () => {
      let empBranchId = userBranchId;
      let empBranchName = userBranchName;

      try {
        let empProfile = null;
        if (userEmployeeId) {
          empProfile = await getEmployeeAddressById(userEmployeeId).catch(() => null);
        }
        if (!empProfile && userId) {
          empProfile = await getEmployeeAddressById(userId).catch(() => null);
        }
        if (!empProfile) {
          const empListRes = await getEmployeesList().catch(() => []);
          const empList = Array.isArray(empListRes) ? empListRes : empListRes?.data || [];
          const found = empList.find(
            (e) =>
              (userId && (e.userId === userId || e.id === userId)) ||
              (userEmail && e.email === userEmail) ||
              (userUsername &&
                (e.name === userUsername ||
                  e.username === userUsername ||
                  (e.fullName && e.fullName.toLowerCase().includes(userUsername.toLowerCase()))))
          );
          if (found) {
            empProfile = found;
          }
        }

        const pData = empProfile?.data || empProfile;
        if (pData?.branchId) {
          empBranchId = pData.branchId;
          empBranchName = pData.branchName || empBranchName;
        }
      } catch (err) {
        console.warn('Lỗi lấy chi nhánh của employee:', err);
      }

      return { empBranchId, empBranchName };
    };

    const initClinicData = async () => {
      try {
        const [rawBranches, empBranchInfo, rawDentists] = await Promise.all([
          getBranches().catch(() => []),
          loadEmployeeBranch(),
          getDentistsList().catch(() => []),
        ]);

        if (isCancelled) return;

        let bList = Array.isArray(rawBranches) ? rawBranches : rawBranches?.data || [];
        bList = bList.map((b) => ({
          branchId: b.branchId || b.id,
          id: b.branchId || b.id,
          branchName: b.branchName || b.name || 'Crown Dental - Trung tâm Nha khoa',
          address: b.address || b.clinicAddress || 'TP. Hồ Chí Minh',
          openHours: b.openHours || '08:00 - 20:00 (Thứ 2 - Chủ nhật)',
          image: b.image || b.imageUrl || 'https://images.unsplash.com/photo-1629909613654-28e377c37b09?auto=format&fit=crop&w=400&q=80',
        }));

        const { empBranchId, empBranchName } = empBranchInfo;

        const defaultBranch = resolveDefaultBranch(bList, {
          isEditMode,
          targetBranchId,
          empBranchId,
          empBranchName,
        });

        const employeeDefaultBranch = resolveDefaultBranch(bList, {
          isEditMode: false,
          targetBranchId: null,
          empBranchId,
          empBranchName,
        });
        if (employeeDefaultBranch) {
          writeCachedEmployeeBranch(userId, employeeDefaultBranch);
        }

        setSelectedBranch((prev) => (isSameBranch(prev, defaultBranch) ? prev : defaultBranch));

        let dList = Array.isArray(rawDentists) ? rawDentists : rawDentists?.data || [];
        const seen = new Set();
        dList = dList
          .filter((d) => {
            const rawName = d.fullName || d.name || d.user?.fullName || d.user?.username || '';
            if (!rawName || seen.has(rawName)) return false;
            seen.add(rawName);
            return true;
          })
          .map((d) => {
            const rawName = d.fullName || d.name || d.user?.fullName || d.user?.username || 'Bác sĩ chuyên khoa';
            const cleanName = cleanDoctorTitle(rawName);
            const listedSpecialties = Array.isArray(d.specializations)
              ? d.specializations.map((specialty) => (
                typeof specialty === 'string'
                  ? specialty
                  : specialty?.name || specialty?.specializationName || specialty?.value
              ))
              : [];
            const certificateSpecialties = (Array.isArray(d.certificates) ? d.certificates : [])
              .filter((certificate) => (certificate.certificateType || certificate.certificate_type) !== 'PRACTICE_LICENSE')
              .map((certificate) => getCertificateTypeLabel(certificate.certificateType || certificate.certificate_type))
              .filter((specialty) => specialty && specialty !== 'Khác');
            const specialtyLabels = [...new Set([
              d.specialization || d.specialty,
              ...listedSpecialties,
              ...certificateSpecialties,
            ].filter((specialty) => typeof specialty === 'string' && specialty.trim()))];
            if (specialtyLabels.length === 0) specialtyLabels.push('Nha khoa tổng quát');
            return {
              id: d.id,
              name: cleanName,
              fullName: cleanName,
              specialization: specialtyLabels.join(', '),
              specialtyLabels,
              rating: 4.9,
              reviewCount: 95,
              experienceYears: d.experienceYears || 10,
              avatar: d.avatar || d.user?.avatar || 'https://images.unsplash.com/photo-1622253692010-333f2da6031d?auto=format&fit=crop&w=300&q=80',
              branchId: d.branchId || d.branch_id || (d.branch && (d.branch.branchId || d.branch.id)) || null,
              branchName: d.branchName || d.branch_name || (d.branch && d.branch.branchName) || '',
            };
          });

        clinicDataCache.key = `${userId || ''}|${userEmployeeId || ''}`;
        clinicDataCache.branches = bList;
        clinicDataCache.empBranchId = empBranchId;
        clinicDataCache.empBranchName = empBranchName;
        clinicDataCache.dentists = dList;

        setDentists(dList);

        // Dentist pre-selection if editing / pre-assigned
        if (targetDentistId || targetDentistName || targetDoctor) {
          const matchDentist = dList.find(
            (d) =>
              d.id === targetDentistId ||
              (targetDentistName && d.name.toLowerCase().includes(targetDentistName.toLowerCase())) ||
              (targetDoctor && d.name.toLowerCase().includes(targetDoctor.toLowerCase()))
          );
          if (matchDentist) setSelectedDentist(matchDentist);
        }
      } catch (err) {
        console.warn('Lỗi tải dữ liệu đặt lịch hẹn:', err);
      }
    };

    initClinicData();

    return () => {
      isCancelled = true;
    };
  }, [
    isEditMode,
    userId,
    userEmployeeId,
    userBranchId,
    userBranchName,
    userEmail,
    userUsername,
    targetBranchId,
    targetDentistId,
    targetDentistName,
    targetDoctor,
  ]);

  // Filtered Services (Reasons / Symptoms) for Step 1
  const filteredServices = useMemo(() => {
    if (activeTab === 'ALL') return services;
    if (activeTab === 'OTHER') {
      return services.filter((s) => !KNOWN_REASON_CATEGORIES.includes(s.category));
    }
    return services.filter((s) => s.category === activeTab);
  }, [services, activeTab]);

  // Danh sách bác sĩ lọc CHÍNH XÁC theo chi nhánh đang chọn (mặc định theo chi nhánh của employee đăng nhập)
  const availableDentists = useMemo(() => {
    if (!selectedBranch) return [];
    const targetBranchId = String(selectedBranch.branchId || selectedBranch.id || '').trim().toLowerCase();
    const targetBranchName = String(selectedBranch.branchName || '').trim().toLowerCase();

    let list = dentists.filter((d) => {
      const dBranchId = String(d.branchId || '').trim().toLowerCase();
      const dBranchName = String(d.branchName || '').trim().toLowerCase();

      // 1. So khớp trực tiếp theo ID chi nhánh
      if (dBranchId && targetBranchId) {
        if (dBranchId === targetBranchId || dBranchId.includes(targetBranchId) || targetBranchId.includes(dBranchId)) {
          return true;
        }
      }

      // 2. So khớp theo Tên chi nhánh
      if (dBranchName && targetBranchName) {
        if (dBranchName === targetBranchName || dBranchName.includes(targetBranchName) || targetBranchName.includes(dBranchName)) {
          return true;
        }
        // Phân tích mã Cơ sở 1 (Q1), Cơ sở 2 (BT)...
        const getBranchCode = (str) => {
          const m = str.match(/cơ\s*sở\s*(\d+)/i) || str.match(/chi\s*nhánh\s*(\d+)/i) || str.match(/branch_?(\w+)/i);
          return m ? m[1].toLowerCase() : null;
        };
        const c1 = getBranchCode(dBranchName) || getBranchCode(dBranchId);
        const c2 = getBranchCode(targetBranchName) || getBranchCode(targetBranchId);
        if (c1 && c2 && c1 === c2) return true;
      }

      return false;
    });

    // Specialty filter
    if (specialtyFilter !== 'ALL') {
      list = list.filter((d) => d.specialization && d.specialization.toLowerCase().includes(specialtyFilter.toLowerCase()));
    }
    return [...list].sort((a, b) =>
      Number(isDentistRecommendedForReason(b, selectedService)) -
      Number(isDentistRecommendedForReason(a, selectedService))
    );
  }, [dentists, selectedBranch, specialtyFilter, selectedService]);

  // Tải lịch hẹn của các bác sĩ thuộc chi nhánh (1 request / bác sĩ, cache trong phiên mở modal)
  useEffect(() => {
    const missingDentists = availableDentists.filter(
      (doc) => doc?.id && isValidUUID(doc.id) && dentistAppointmentsMap[doc.id] === undefined
    );
    if (missingDentists.length === 0) return;

    let isMounted = true;
    setLoadingDentistSchedules(true);

    Promise.all(
      missingDentists.map(async (doc) => {
        try {
          const list = await getDentistAppointments(doc.id);
          return [doc.id, Array.isArray(list) ? list : []];
        } catch (err) {
          console.warn('Lỗi tải lịch bác sĩ:', doc.id, err);
          return [doc.id, []];
        }
      })
    )
      .then((entries) => {
        if (!isMounted) return;
        setDentistAppointmentsMap((prev) => {
          const next = { ...prev };
          entries.forEach(([id, list]) => {
            next[id] = list;
          });
          return next;
        });
      })
      .finally(() => {
        if (isMounted) setLoadingDentistSchedules(false);
      });

    return () => {
      isMounted = false;
    };
  }, [availableDentists, dentistAppointmentsMap]);

  // Helper tính các khung giờ rảnh của từng bác sĩ theo ngày đang chọn
  const getDoctorAvailabilityForDate = (doctorId) => {
    const rawList = dentistAppointmentsMap[doctorId];
    if (rawList === undefined) {
      return { loading: true, freeSlots: [], bookedSlots: [], totalFutureSlots: 0 };
    }
    const excludeId = isEditMode ? targetData?.id : null;
    const booked = extractBookedTimesForDate(rawList, selectedDate, excludeId);
    const futureSlots = BOOKABLE_SLOT_TIMES.filter((t) => !isPastTimeSlot(selectedDate, t, now));
    const freeSlots = futureSlots.filter((t) => !booked.includes(t));
    return {
      loading: false,
      freeSlots,
      bookedSlots: booked.filter((t) => futureSlots.includes(t)),
      totalFutureSlots: futureSlots.length,
    };
  };

  // Kiểm tra danh sách khung giờ đã có lịch hẹn của bác sĩ từ DB theo ngày đã chọn
  useEffect(() => {
    if (!selectedDentist?.id || !selectedDate) {
      setBookedTimes([]);
      return;
    }

    const excludeId = isEditMode ? targetData?.id : null;
    if (dentistAppointmentsMap[selectedDentist.id] !== undefined) {
      setBookedTimes(
        extractBookedTimesForDate(dentistAppointmentsMap[selectedDentist.id], selectedDate, excludeId)
      );
      setLoadingSlots(false);
      return;
    }

    let isMounted = true;
    setLoadingSlots(true);

    getDentistBookedTimesByDate(selectedDentist.id, selectedDate, excludeId)
      .then((times) => {
        if (!isMounted) return;
        setBookedTimes(times);
      })
      .catch((err) => {
        console.warn('Lỗi lấy danh sách giờ hẹn đã đặt của bác sĩ:', err);
        if (isMounted) setBookedTimes([]);
      })
      .finally(() => {
        if (isMounted) setLoadingSlots(false);
      });

    return () => {
      isMounted = false;
    };
  }, [selectedDentist?.id, selectedDate, isEditMode, targetData?.id, dentistAppointmentsMap]);

  // Ensure a dentist is selected when branch changes
  useEffect(() => {
    if (availableDentists.length > 0) {
      const isStillAvailable = availableDentists.some((d) => d.id === selectedDentist?.id);
      if (!isStillAvailable) {
        setSelectedDentist(availableDentists[0]);
      }
    } else {
      setSelectedDentist(null);
    }
  }, [availableDentists, selectedDentist]);

  // Mini Calendar generation logic for Step 3
  const todayStr = getTodayYMD();
  const currentTimeHM = getCurrentTimeHM(now);
  const isSelectedDateToday = selectedDate === todayStr;

  const visibleMorningSlots = useMemo(
    () => MORNING_SLOTS.filter((time) => !isPastTimeSlot(selectedDate, time, now)),
    [selectedDate, now]
  );
  const visibleAfternoonSlots = useMemo(
    () => AFTERNOON_SLOTS.filter((time) => !isPastTimeSlot(selectedDate, time, now)),
    [selectedDate, now]
  );
  const visibleEveningSlots = useMemo(
    () => EVENING_SLOTS.filter((time) => !isPastTimeSlot(selectedDate, time, now)),
    [selectedDate, now]
  );
  const visibleAllSlots = useMemo(
    () => [...visibleMorningSlots, ...visibleAfternoonSlots, ...visibleEveningSlots],
    [visibleMorningSlots, visibleAfternoonSlots, visibleEveningSlots]
  );
  const availableFreeSlots = useMemo(
    () => visibleAllSlots.filter((time) => !bookedTimes.includes(time)),
    [visibleAllSlots, bookedTimes]
  );
  const bookedVisibleCount = useMemo(
    () => visibleAllSlots.filter((time) => bookedTimes.includes(time)).length,
    [visibleAllSlots, bookedTimes]
  );

  const selectableTimeOptions = useMemo(
    () => getSelectableTimeOptions(selectedDate, now, 8, 20),
    [selectedDate, now]
  );

  const handleCustomTimeChange = async (time) => {
    if (!time) return;
    if (isPastTimeSlot(selectedDate, time, new Date())) {
      toast.error('Khung giờ này đã qua so với giờ hiện tại, vui lòng chọn giờ khác.');
      return;
    }
    if (time < '08:00' || time > '20:00') {
      toast.error('Vui lòng chọn giờ trong khung làm việc (08:00 - 20:00).');
      return;
    }
    if (bookedTimes.includes(time)) {
      toast.error('Khung giờ này đã có lịch của bác sĩ.');
      return;
    }
    if (selectedDentist?.id && selectedDate) {
      try {
        const appointments = await checkDentistAppointmentSlot(
          selectedDentist.id,
          selectedDate,
          time
        );
        const hasConflict = appointments.some(
          (appointment) =>
            !isEditMode ||
            String(appointment.id) !== String(targetData?.id)
        );
        if (hasConflict) {
          toast.error('Khung giờ này đã có lịch của bác sĩ.');
          return;
        }
      } catch (error) {
        console.warn('Lỗi kiểm tra giờ hẹn tùy ý:', error);
        toast.error('Không thể kiểm tra khung giờ này.');
        return;
      }
    }
    setSelectedTime(time);
  };

  // Tự động chọn khung giờ khả dụng tiếp theo nếu giờ hiện tại bị quá hoặc trùng lịch
  useEffect(() => {
    if (loadingSlots) return;
    setSelectedTime((currentTime) => {
      const invalidTime =
        !currentTime ||
        isPastTimeSlot(selectedDate, currentTime, now) ||
        bookedTimes.includes(currentTime);
      if (!invalidTime) return currentTime;
      return availableFreeSlots[0] || '';
    });
  }, [selectedDate, bookedTimes, now, loadingSlots, availableFreeSlots]);

  const isPrevMonthDisabled = useMemo(() => {
    return (
      calendarMonth.getFullYear() < now.getFullYear() ||
      (calendarMonth.getFullYear() === now.getFullYear() &&
        calendarMonth.getMonth() <= now.getMonth())
    );
  }, [calendarMonth, now]);

  const calendarDays = useMemo(() => {
    const year = calendarMonth.getFullYear();
    const month = calendarMonth.getMonth();

    const firstDayOfMonth = new Date(year, month, 1);
    const lastDayOfMonth = new Date(year, month + 1, 0);

    let startDay = firstDayOfMonth.getDay();
    startDay = startDay === 0 ? 7 : startDay; // T2 là 1, CN là 7

    const totalDays = lastDayOfMonth.getDate();
    const days = [];

    // Ngày của tháng trước
    const prevMonthLastDay = new Date(year, month, 0).getDate();
    for (let i = startDay - 1; i > 0; i--) {
      const d = new Date(year, month - 1, prevMonthLastDay - i + 1);
      days.push({
        date: d,
        dateString: formatYMD(d),
        dayNumber: prevMonthLastDay - i + 1,
        isCurrentMonth: false,
      });
    }

    // Ngày trong tháng hiện tại
    for (let i = 1; i <= totalDays; i++) {
      const d = new Date(year, month, i);
      days.push({
        date: d,
        dateString: formatYMD(d),
        dayNumber: i,
        isCurrentMonth: true,
      });
    }

    // Ngày của tháng sau để đủ 42 ô
    const remainingSlots = 42 - days.length;
    for (let i = 1; i <= remainingSlots; i++) {
      const d = new Date(year, month + 1, i);
      days.push({
        date: d,
        dateString: formatYMD(d),
        dayNumber: i,
        isCurrentMonth: false,
      });
    }

    return days;
  }, [calendarMonth]);

  // Format chosen date for Vietnamese display
  const formattedSelectedDate = useMemo(() => {
    if (!selectedDate) return '';
    try {
      const parts = selectedDate.split('-');
      const d = new Date(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2]));
      const dayNames = ['Chủ nhật', 'Thứ 2', 'Thứ 3', 'Thứ 4', 'Thứ 5', 'Thứ 6', 'Thứ 7'];
      const dayName = dayNames[d.getDay()];
      return `${dayName}, ${String(d.getDate()).padStart(2, '0')}/${String(d.getMonth() + 1).padStart(2, '0')}/${d.getFullYear()}`;
    } catch (e) {
      return selectedDate;
    }
  }, [selectedDate]);

  // Handle final submission (Tạo lịch hoặc Đổi lịch)
  const handleSubmit = async (e) => {
    if (e && e.preventDefault) e.preventDefault();

    if (isEditMode && editBlockReason) {
      toast.error(editBlockReason);
      return;
    }

    {
      const errs = validatePatientInfo(patientInfo, { requireEmail: !isEditMode });
      if (Object.keys(errs).length > 0) {
        setPatientTouched({ fullName: true, phone: true, email: true });
        toast.error(Object.values(errs)[0]);
        setStep(1);
        return;
      }
    }

    if (!selectedDentist) {
      toast.error('Vui lòng chọn bác sĩ phụ trách ca khám!');
      setStep(2);
      return;
    }

    if (!selectedDate || !selectedTime) {
      toast.error('Vui lòng chọn ngày và giờ khám!');
      setStep(3);
      return;
    }
    if (selectedDate < todayStr) {
      toast.error('Không thể đặt lịch khám cho ngày đã qua! Vui lòng chọn từ hôm nay trở đi.');
      setStep(3);
      return;
    }
    if (isPastTimeSlot(selectedDate, selectedTime, new Date())) {
      toast.error('Khung giờ này đã qua so với giờ hiện tại, vui lòng chọn khung giờ khác.');
      setStep(3);
      return;
    }
    if (bookedTimes.includes(selectedTime)) {
      toast.error('Khung giờ này đã có lịch của bác sĩ, vui lòng chọn giờ khác.');
      setStep(3);
      return;
    }


    setSubmitting(true);
    try {
      const aptId = targetData?.appointmentId || targetData?.id || null;
      const reqId = targetData?.requestId || targetData?.id || null;
      const finalReason = selectedService?.serviceName || customReasonText || 'Khám tổng quát';

      const payloadData = {
        requestId: isValidUUID(reqId) && !isEditMode ? reqId : null,
        patientId: isValidUUID(targetData?.patientId) ? targetData.patientId : null,
        branchId: selectedBranch?.branchId || selectedBranch?.id || null,
        branchName: selectedBranch?.branchName || null,
        fullName: normalizeName(patientInfo.fullName),
        phone: patientInfo.phone.trim(),
        email: patientInfo.email?.trim() || '',
        gender: patientInfo.gender || 'Nam',
        dentistId: isValidUUID(selectedDentist?.id) ? selectedDentist.id : null,
        roomId: null, // Đã bỏ trường phòng khám theo yêu cầu
        appointmentDate: selectedDate,
        appointmentTime: selectedTime,
        reason: finalReason.trim(),
        notes: appointmentNotes.trim(),
        status: isEditMode
          ? targetData?.status === 'PENDING' && selectedDentist?.id
            ? 'CONFIRMED'
            : targetData?.status || 'CONFIRMED'
          : undefined,
      };

      if (isEditMode && aptId && !String(aptId).startsWith('mock-')) {
        await updateAppointment(aptId, payloadData);
        toast.success(`Đã đổi lịch khám thành công cho bệnh nhân ${patientInfo.fullName}!`);
      } else {
        await createAppointment(payloadData);
        toast.success(`Đã tạo lịch khám thành công cho bác sĩ ${selectedDentist.name}!`);
      }

      if (onSuccess) onSuccess();
      onClose();
    } catch (err) {
      console.error('Lỗi khi lưu lịch hẹn:', err);
      toast.error(err.response?.data?.message || 'Thao tác thất bại. Vui lòng kiểm tra lại!');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-2 sm:p-4 backdrop-blur-xs animate-in fade-in duration-200"
    >
      <div className="w-full max-w-4xl rounded-xl bg-white shadow-2xl border border-slate-200 overflow-hidden max-h-[96vh] flex flex-col font-sans text-xs">
        {/* Modal Header */}
        <div className="flex items-center justify-between border-b border-teal-800/40 bg-teal-800 px-5 py-3.5 text-white shrink-0 shadow-2xs">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-white/15 border border-white/20 text-white shadow-2xs shrink-0">
              <Stethoscope size={20} />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <span className="text-[10px] font-extrabold uppercase tracking-wider text-teal-200">
                  {isEditMode ? 'Xếp / Đổi Lịch Khám Bệnh Nhân' : 'Đặt Lịch Khám Bệnh Nhân'}
                </span>
                <span className="rounded-full bg-white/20 px-2 py-0.5 text-[9px] font-bold text-white flex items-center gap-1">
                  <Sparkles size={10} /> Đã kết nối Hệ thống Bác sĩ
                </span>
              </div>
              <h3 className="text-base font-extrabold leading-tight text-white tracking-wide">
                {isEditMode ? 'Cập Nhật & Phân Công Ca Khám' : 'Phân Công Bác Sĩ & Tạo Ca Khám'}
              </h3>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-teal-100 hover:bg-white/15 hover:text-white transition-colors cursor-pointer"
          >
            <X size={18} />
          </button>
        </div>

        {/* Stepper Progress Bar (Giống như bên role patient) */}
        <div className="px-5 py-2.5 bg-slate-50 border-b border-slate-200 shrink-0">
          <div className="flex items-center justify-between max-w-2xl mx-auto">
            {/* Step 1 */}
            <div
              onClick={() => setStep(1)}
              className="flex items-center gap-2 cursor-pointer select-none"
            >
              <div
                className={`h-6.5 w-6.5 rounded-full flex items-center justify-center text-xs font-bold transition-all ${step === 1
                  ? 'bg-teal-700 text-white ring-2 ring-teal-700/20 shadow-xs'
                  : step > 1
                    ? 'bg-teal-700 text-white'
                    : 'bg-slate-200 text-slate-500'
                  }`}
              >
                {step > 1 ? <Check className="h-3 w-3 stroke-[3]" /> : '1'}
              </div>
              <span className={`text-xs font-semibold ${step === 1 ? 'text-teal-800 font-bold' : step > 1 ? 'text-slate-700' : 'text-slate-400'}`}>
                Thông tin & Lý do khám
              </span>
            </div>

            <div className={`flex-1 h-[1.5px] mx-3 transition-colors ${step >= 2 ? 'bg-teal-700' : 'bg-slate-200'}`} />

            {/* Step 2 */}
            <div
              onClick={() => step > 2 && setStep(2)}
              className={`flex items-center gap-2 select-none ${step >= 2 ? 'cursor-pointer' : 'cursor-default'}`}
            >
              <div
                className={`h-6.5 w-6.5 rounded-full flex items-center justify-center text-xs font-bold transition-all ${step === 2
                  ? 'bg-teal-700 text-white ring-2 ring-teal-700/20 shadow-xs'
                  : step > 2
                    ? 'bg-teal-700 text-white'
                    : 'bg-slate-200 text-slate-500'
                  }`}
              >
                {step > 2 ? <Check className="h-3 w-3 stroke-[3]" /> : '2'}
              </div>
              <span className={`text-xs font-semibold ${step === 2 ? 'text-teal-800 font-bold' : step > 2 ? 'text-slate-700' : 'text-slate-400'}`}>
                Chi nhánh & Bác sĩ
              </span>
            </div>

            <div className={`flex-1 h-[1.5px] mx-3 transition-colors ${step >= 3 ? 'bg-teal-700' : 'bg-slate-200'}`} />

            {/* Step 3 */}
            <div
              onClick={() => step > 3 && setStep(3)}
              className={`flex items-center gap-2 select-none ${step >= 3 ? 'cursor-pointer' : 'cursor-default'}`}
            >
              <div
                className={`h-6.5 w-6.5 rounded-full flex items-center justify-center text-xs font-bold transition-all ${step === 3
                  ? 'bg-teal-700 text-white ring-2 ring-teal-700/20 shadow-xs'
                  : step > 3
                    ? 'bg-teal-700 text-white'
                    : 'bg-slate-200 text-slate-500'
                  }`}
              >
                {step > 3 ? <Check className="h-3 w-3 stroke-[3]" /> : '3'}
              </div>
              <span className={`text-xs font-semibold ${step === 3 ? 'text-teal-800 font-bold' : step > 3 ? 'text-slate-700' : 'text-slate-400'}`}>
                Thời gian khám
              </span>
            </div>

            <div className={`flex-1 h-[1.5px] mx-3 transition-colors ${step >= 4 ? 'bg-teal-700' : 'bg-slate-200'}`} />

            {/* Step 4 */}
            <div className="flex items-center gap-2 select-none">
              <div
                className={`h-6.5 w-6.5 rounded-full flex items-center justify-center text-xs font-bold transition-all ${step === 4
                  ? 'bg-teal-700 text-white ring-2 ring-teal-700/20 shadow-xs'
                  : 'bg-slate-200 text-slate-500'
                  }`}
              >
                4
              </div>
              <span className={`text-xs font-semibold ${step === 4 ? 'text-teal-800 font-bold' : 'text-slate-400'}`}>
                Xác nhận
              </span>
            </div>
          </div>
        </div>

        {/* Modal Main Body */}
        <div className="flex-1 overflow-y-auto p-4 sm:p-5 bg-slate-50/60">
          {/* ================= STEP 1: THÔNG TIN BỆNH NHÂN & LÝ DO KHÁM ================= */}
          {step === 1 && (
            <div className="space-y-3.5 animate-in fade-in duration-150">
              {/* PHẦN NHẬP THÔNG TIN BỆNH NHÂN (ĐƯỢC CHUYỂN LÊN ĐẦU THEO YÊU CẦU) */}
              <div className="bg-white p-3.5 rounded-lg border border-slate-200 shadow-2xs space-y-3">
                <div className="flex items-center justify-between pb-2 border-b border-slate-100">
                  <div className="flex items-center gap-1.5">
                    <div className="h-5.5 w-5.5 rounded bg-teal-50 text-teal-700 flex items-center justify-center">
                      <User size={13} />
                    </div>
                    <h3 className="text-xs font-bold uppercase tracking-wider text-slate-800">
                      Thông tin bệnh nhân
                    </h3>
                  </div>
                  <span className="text-[11px] text-slate-400 font-medium">Bắt buộc Họ tên & SĐT</span>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-12 gap-3 text-xs">
                  {/* Họ và tên */}
                  <div className="col-span-1 sm:col-span-1 lg:col-span-5">
                    <label className="block text-[11px] font-bold text-slate-700 mb-1">
                      Họ và tên bệnh nhân <span className="text-rose-500">*</span>
                    </label>
                    <div className="relative">
                      <input
                        type="text"
                        required
                        value={patientInfo.fullName}
                        maxLength={100}
                        onChange={(e) =>
                          setPatientInfo((prev) => ({ ...prev, fullName: e.target.value }))
                        }
                        onBlur={(e) => {
                          const normalized = normalizeName(e.target.value);
                          setPatientTouched((t) => ({ ...t, fullName: true }));
                          setPatientInfo((prev) => ({ ...prev, fullName: normalized }));
                        }}
                        placeholder="Ví dụ: Nguyễn Văn An"
                        className={`w-full pl-8 pr-3 py-2 rounded-md border text-xs font-semibold text-slate-800 focus:outline-none focus:ring-1 shadow-2xs ${showFieldError('fullName') ? 'border-rose-400 focus:ring-rose-500 focus:border-rose-500' : 'border-slate-300 focus:ring-teal-700 focus:border-teal-700'}`}
                      />
                      <User className="absolute left-2.5 top-2.5 h-3.5 w-3.5 text-slate-400" />
                    </div>
                    {showFieldError('fullName') && (
                      <p className="mt-1 text-[11px] font-medium text-rose-500">{patientErrors.fullName}</p>
                    )}
                  </div>

                  {/* Số điện thoại */}
                  <div className="col-span-1 sm:col-span-1 lg:col-span-4">
                    <label className="block text-[11px] font-bold text-slate-700 mb-1">
                      Số điện thoại <span className="text-rose-500">*</span>
                    </label>
                    <div className="relative">
                      <input
                        type="tel"
                        required
                        value={patientInfo.phone}
                        inputMode="numeric"
                        pattern="0[0-9]{9}"
                        maxLength={10}
                        onChange={(e) => setPatientInfo({ ...patientInfo, phone: sanitizePhone(e.target.value) })}
                        onBlur={() => setPatientTouched((t) => ({ ...t, phone: true }))}
                        placeholder="09xx xxx xxx"
                        className={`w-full pl-8 pr-3 py-2 rounded-md border text-xs font-semibold text-slate-800 focus:outline-none focus:ring-1 shadow-2xs ${showFieldError('phone') ? 'border-rose-400 focus:ring-rose-500 focus:border-rose-500' : 'border-slate-300 focus:ring-teal-700 focus:border-teal-700'}`}
                      />
                      <Phone className="absolute left-2.5 top-2.5 h-3.5 w-3.5 text-slate-400" />
                    </div>
                    {showFieldError('phone') && (
                      <p className="mt-1 text-[11px] font-medium text-rose-500">{patientErrors.phone}</p>
                    )}
                  </div>

                  {/* Giới tính */}
                  <div className="col-span-1 sm:col-span-1 lg:col-span-3">
                    <label className="block text-[11px] font-bold text-slate-700 mb-1">
                      Giới tính
                    </label>
                    <select
                      value={patientInfo.gender}
                      onChange={(e) => setPatientInfo({ ...patientInfo, gender: e.target.value })}
                      className="w-full px-3 py-2 rounded-md border border-slate-300 text-xs font-semibold text-slate-800 focus:outline-none focus:ring-1 focus:ring-teal-700 focus:border-teal-700 bg-white cursor-pointer shadow-2xs h-[36px]"
                    >
                      <option value="Nam">Nam</option>
                      <option value="Nữ">Nữ</option>
                      <option value="Khác">Khác</option>
                    </select>
                  </div>

                  {/* Email nhận lịch hẹn */}
                  <div className="col-span-1 sm:col-span-1 lg:col-span-5">
                    <label className="block text-[11px] font-bold text-slate-700 mb-1" htmlFor="appointment-email">
                      Email nhận lịch hẹn <span className="text-rose-500">*</span>
                    </label>
                    <div className="relative">
                      <input
                        id="appointment-email"
                        type="email"
                        maxLength={254}
                        required={!isEditMode}
                        value={patientInfo.email || ''}
                        disabled={isEditMode}
                        onChange={(event) => setPatientInfo({ ...patientInfo, email: event.target.value.replace(/\s/g, '') })}
                        onBlur={() => setPatientTouched((t) => ({ ...t, email: true }))}
                        placeholder="ban@example.com"
                        className={`w-full pl-8 pr-3 py-2 rounded-md border text-xs font-semibold text-slate-800 focus:outline-none focus:ring-1 shadow-2xs disabled:bg-slate-50 disabled:text-slate-500 ${showFieldError('email') ? 'border-rose-400 focus:ring-rose-500 focus:border-rose-500' : 'border-slate-300 focus:ring-teal-700 focus:border-teal-700'}`}
                      />
                      <Mail className="absolute left-2.5 top-2.5 h-3.5 w-3.5 text-slate-400" />
                    </div>
                    {showFieldError('email') && (
                      <p className="mt-1 text-[11px] font-medium text-rose-500">{patientErrors.email}</p>
                    )}
                  </div>

                  {/* Chi nhánh tiếp nhận khám */}
                  <div className="col-span-1 sm:col-span-2 lg:col-span-7">
                    <label className="block text-[11px] font-bold text-slate-700 mb-1">
                      Chi nhánh tiếp nhận khám
                    </label>
                    <div className="min-h-[54px] px-3 py-2 rounded-md bg-teal-50/70 border border-teal-200/80 flex items-start gap-2 text-xs text-teal-900 font-medium">
                      <Building size={14} className="text-teal-700 shrink-0 mt-0.5" />
                      <div className="min-w-0 flex-1">
                        <p className="font-bold text-slate-800 leading-4 min-h-[16px] truncate">
                          {selectedBranch?.branchName || 'Chi nhánh Crown Dental'}
                        </p>
                        <p className="text-[11px] leading-4 min-h-[16px] text-slate-500 truncate mt-0.5">
                          {selectedBranch?.address || '\u00A0'}
                        </p>
                      </div>
                      {/* <span className="shrink-0 text-[10px] font-bold text-teal-700 bg-teal-100/90 px-1.5 py-0.5 rounded">
                        Cố định
                      </span> */}
                    </div>
                  </div>
                </div>
              </div>

              {/* Title & Tabs Chọn dịch vụ / Lý do khám */}
              <div>
                <div className="flex flex-wrap items-center justify-between gap-2 pb-1.5 border-b border-slate-200">
                  <h3 className="text-xs font-bold uppercase tracking-wider text-slate-800 flex items-center gap-1.5">
                    <FileText size={14} className="text-teal-700" />
                    Lý do khám bệnh <span className="text-rose-500">*</span>
                  </h3>
                  <span className="max-w-full text-[11px] text-teal-800 font-semibold bg-teal-50 px-2 py-0.5 rounded border border-teal-200 wrap-break-word">
                    Đã chọn: {selectedService?.serviceName || 'Chưa chọn'}
                  </span>
                </div>

                {/* Filter Tabs */}
                <div className="flex items-center gap-1.5 overflow-x-auto py-2 scrollbar-none">
                  {SERVICE_TABS.map((tab) => (
                    <button
                      key={tab.id}
                      type="button"
                      onClick={() => {
                        setActiveTab(tab.id);
                        if (tab.id === 'OTHER') {
                          setIsCustomReason(true);
                          if (!customReasonText) {
                            setSelectedService({
                              id: 'custom',
                              serviceName: 'Khám theo yêu cầu',
                              price: 0,
                              estimatedDuration: 30,
                              description: 'Khám theo yêu cầu bệnh nhân',
                              category: 'OTHER',
                              categoryLabel: 'Khác',
                            });
                          }
                        }
                      }}
                      className={`shrink-0 px-2.5 py-1 rounded-md text-xs font-semibold transition-all cursor-pointer ${activeTab === tab.id
                        ? 'bg-teal-700 text-white shadow-2xs'
                        : 'bg-white text-slate-600 hover:bg-teal-50 border border-slate-200'
                        }`}
                    >
                      {tab.label}
                    </button>
                  ))}
                </div>
              </div>

              {/* Ô nhập lý do tùy ý khi chọn tab Khác */}
              {activeTab === 'OTHER' && (
                <div className="bg-white p-3 rounded-lg border border-teal-700/40 bg-teal-50/30 shadow-2xs space-y-1.5 animate-in fade-in duration-100">
                  <label className="block text-[11px] font-bold text-slate-800">
                    Nhập chi tiết lý do khám / triệu chứng bệnh nhân gặp phải: <span className="text-rose-500">*</span>
                  </label>
                  <input
                    type="text"
                    value={customReasonText}
                    onChange={(e) => {
                      const val = e.target.value;
                      setCustomReasonText(val);
                      setIsCustomReason(true);
                      setSelectedService({
                        id: 'custom',
                        serviceName: val || 'Khám theo yêu cầu',
                        price: 0,
                        estimatedDuration: 30,
                        description: val || 'Triệu chứng / lý do do bệnh nhân cung cấp',
                        category: 'OTHER',
                        categoryLabel: 'Lý do khác',
                      });
                    }}
                    placeholder="Ví dụ: Đau nhức răng hàm dưới bên trái khi ăn đồ lạnh, sưng lợi 2 ngày..."
                    className="w-full px-3 py-2 rounded-md border border-slate-300 text-xs font-semibold text-slate-800 focus:border-teal-700 focus:outline-none focus:ring-1 focus:ring-teal-700/30 bg-white"
                  />
                </div>
              )}

              {/* Reason / Symptom Cards Grid */}
              {loadingServices ? (
                <div className="p-8 text-center bg-white rounded-lg border border-slate-200">
                  <div className="h-6 w-6 border-2 border-teal-700 border-t-transparent rounded-full animate-spin mx-auto mb-2" />
                  <p className="text-xs font-semibold text-slate-600">Đang tải danh mục lý do khám bệnh...</p>
                </div>
              ) : (
                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2.5 max-h-[380px] overflow-y-auto pr-1">
                  {filteredServices.map((srv) => {
                    const isSelected = selectedService?.serviceName === srv.serviceName;
                    return (
                      <div
                        key={srv.id}
                        onClick={() => {
                          setSelectedService(srv);
                          setIsCustomReason(false);
                        }}
                        className={`relative p-3 rounded-lg border transition-all cursor-pointer flex flex-col justify-between select-none ${isSelected
                          ? 'border-teal-700 bg-teal-50/50 shadow-2xs ring-1 ring-teal-700/30'
                          : 'border-slate-200 bg-white hover:border-teal-700/40 hover:shadow-2xs'
                          }`}
                      >
                        <div className="flex items-start justify-between gap-2.5">
                          <DentalToothIcon className="w-8 h-8 rounded-md" />
                          <div
                            className={`h-4 w-4 rounded-full border flex items-center justify-center transition-all ${isSelected ? 'border-teal-700 bg-teal-700 text-white' : 'border-slate-300 bg-white'
                              }`}
                          >
                            {isSelected && <Check className="h-2.5 w-2.5 stroke-[3]" />}
                          </div>
                        </div>

                        <div className="mt-2">
                          <div className="flex items-center justify-between gap-1">
                            <h4 className="text-xs font-bold text-slate-800 line-clamp-1">
                              {srv.serviceName}
                            </h4>
                          </div>
                          <p className="text-[11px] text-slate-500 mt-0.5 line-clamp-2 leading-relaxed">
                            {srv.description}
                          </p>
                        </div>

                        <div className="mt-2.5 pt-2 border-t border-slate-100 flex items-center justify-between text-xs">
                          <span className="inline-flex items-center gap-1 text-slate-500 text-[11px] font-medium">
                            <Clock className="h-3 w-3 text-slate-400" />
                            ~{srv.estimatedDuration} phút
                          </span>
                          <span className="text-[10px] font-semibold text-teal-800 bg-teal-50 px-2 py-0.5 rounded border border-teal-200">
                            {srv.categoryLabel || 'Khám & Tư vấn'}
                          </span>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          )}

          {/* ================= STEP 2: CHỌN CHI NHÁNH & BÁC SĨ ================= */}
          {step === 2 && (
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-3.5 animate-in fade-in duration-150">
              {/* Left Column: Chi nhánh tiếp nhận khám (Readonly theo tài khoản nhân viên đang đăng nhập) */}
              <div className="lg:col-span-5 space-y-2.5">
                <div className="flex items-center justify-between pb-1 border-b border-slate-200">
                  <h3 className="text-xs font-bold uppercase tracking-wider text-slate-700 flex items-center gap-1.5">
                    <Building className="h-3.5 w-3.5 text-teal-700" />
                    Chi nhánh tiếp nhận khám
                  </h3>
                  <span className="text-[10px] font-bold text-teal-800 bg-teal-100/90 px-2 py-0.5 rounded border border-teal-200 flex items-center gap-1">
                    <ShieldCheck size={11} /> Cố định theo tài khoản
                  </span>
                </div>

                {selectedBranch ? (
                  <div className="p-3 rounded-lg border border-teal-700 bg-teal-50/50 shadow-2xs ring-1 ring-teal-700/30 flex gap-3 select-none">
                    <img
                      src={selectedBranch.image}
                      alt={selectedBranch.branchName}
                      className="h-16 w-16 rounded-md object-cover border border-slate-200 shrink-0 shadow-2xs"
                    />
                    <div className="flex-1 min-w-0">
                      <div className="flex items-center justify-between gap-1.5">
                        <h4 className="text-xs font-bold text-slate-800 leading-tight">{selectedBranch.branchName}</h4>
                        <div className="h-4 w-4 rounded-full border border-teal-700 bg-teal-700 text-white flex items-center justify-center shrink-0">
                          <Check className="h-2.5 w-2.5 stroke-[3]" />
                        </div>
                      </div>
                      <span className="text-[9px] font-bold text-teal-800 bg-teal-100/90 border border-teal-200 px-1.5 py-0.2 rounded mt-1 inline-block">
                        Chi nhánh của bạn (Readonly)
                      </span>
                      <p className="text-[11px] text-slate-600 mt-1.5 line-clamp-2 flex items-start gap-1">
                        <MapPin className="h-3 w-3 text-slate-400 shrink-0 mt-0.5" />
                        <span>{selectedBranch.address}</span>
                      </p>
                      <p className="text-[10px] text-slate-500 mt-1 flex items-center gap-1">
                        <Clock className="h-3 w-3 text-slate-400 shrink-0" />
                        <span>{selectedBranch.openHours}</span>
                      </p>
                    </div>
                  </div>
                ) : (
                  <div className="p-4 rounded-lg border border-slate-200 bg-white text-center text-slate-500 text-xs">
                    Đang tải chi nhánh của nhân viên...
                  </div>
                )}


              </div>

              {/* Right Column: Chọn bác sĩ */}
              <div className="lg:col-span-7 space-y-2.5">
                <div className="flex flex-wrap items-center justify-between gap-2 pb-1.5 border-b border-slate-200">
                  <div>
                    <h3 className="text-xs font-bold uppercase tracking-wider text-slate-700 flex items-center gap-1.5">
                      <Stethoscope className="h-3.5 w-3.5 text-teal-700" />
                      Bác sĩ phụ trách chuyên môn <span className="text-rose-500">*</span>
                    </h3>
                    <p className="text-[10px] text-teal-700 font-medium mt-0.5">
                      Hiển thị {availableDentists.length} bác sĩ thuộc {selectedBranch?.branchName || 'chi nhánh'}
                    </p>
                    {recommendedSpecialties.length > 0 && (
                      <p className="text-[10px] text-teal-700 font-medium mt-0.5">
                        Gợi ý theo lý do khám: <strong>{recommendedSpecialties.join(', ')}</strong>. Bác sĩ phù hợp được ưu tiên hiển thị.
                      </p>
                    )}
                  </div>

                  <div className="flex items-center gap-1.5">
                    {/* Specialty Filter Dropdown */}
                    <select
                      value={specialtyFilter}
                      onChange={(e) => setSpecialtyFilter(e.target.value)}
                      className="text-xs font-semibold text-slate-700 bg-white border border-slate-200 rounded-md px-2 py-1 focus:outline-none focus:ring-1 focus:ring-teal-700"
                    >
                      <option value="ALL">Tất cả chuyên khoa</option>
                      <option value="Implant">Implant</option>
                      <option value="Răng sứ">Răng sứ thẩm mỹ</option>
                      <option value="Nha chu">Nha chu</option>
                      <option value="Tổng quát">Tổng quát</option>
                      <option value="Niềng">Niềng răng</option>
                    </select>
                  </div>
                </div>

                {/* Quick date selector to view each doctor's free slots */}
                <div className="flex flex-wrap items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg bg-white border border-slate-200">
                  <span className="text-[11px] font-semibold text-slate-600 flex items-center gap-1.5">
                    <Calendar className="h-3.5 w-3.5 text-teal-700" />
                    Xem giờ trống ngày:
                    <strong className="text-teal-800">{formatShortDateVI(selectedDate)}</strong>
                  </span>
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => {
                        const d = new Date();
                        setSelectedDate(formatYMD(d));
                        setCalendarMonth(new Date(d.getFullYear(), d.getMonth(), 1));
                      }}
                      className={`px-2 py-0.5 rounded text-[10px] font-bold border transition-colors cursor-pointer ${
                        isSelectedDateToday
                          ? 'bg-teal-700 text-white border-teal-700'
                          : 'bg-slate-50 text-teal-700 border-teal-700/30 hover:bg-teal-50'
                      }`}
                    >
                      Hôm nay
                    </button>
                    <input
                      type="date"
                      min={todayStr}
                      value={selectedDate}
                      onChange={(e) => {
                        const val = e.target.value;
                        if (!val || val < todayStr) return;
                        setSelectedDate(val);
                        const parts = val.split('-');
                        if (parts.length === 3) {
                          setCalendarMonth(new Date(Number(parts[0]), Number(parts[1]) - 1, 1));
                        }
                      }}
                      className="px-2 py-0.5 text-[11px] font-bold text-slate-800 bg-slate-50 border border-slate-200 rounded focus:outline-none focus:ring-1 focus:ring-teal-700 cursor-pointer"
                    />
                  </div>
                </div>

                <div className="space-y-2 overflow-y-auto pr-1 max-h-[400px]">
                  {availableDentists.length === 0 ? (
                    <div className="p-6 text-center bg-white rounded-lg border border-slate-200">
                      <User className="h-7 w-7 text-slate-300 mx-auto mb-1.5" />
                      <p className="text-xs font-bold text-slate-600">Không tìm thấy bác sĩ tại {selectedBranch?.branchName || 'chi nhánh này'}</p>
                      <p className="text-[11px] text-slate-400 mt-0.5">Vui lòng kiểm tra phân công chi nhánh hoặc chọn bộ lọc chuyên khoa khác</p>
                    </div>
                  ) : (
                    availableDentists.map((doc) => {
                      const isSelected = selectedDentist?.id === doc.id;
                      const avail = getDoctorAvailabilityForDate(doc.id);
                      return (
                        <div
                          key={doc.id}
                          className={`p-2.5 rounded-lg border transition-all space-y-2 select-none ${isSelected
                            ? 'border-teal-700 bg-teal-50/50 shadow-2xs ring-1 ring-teal-700/30'
                            : 'border-slate-200 bg-white hover:border-teal-700/40'
                            }`}
                        >
                          <div className="flex items-center justify-between gap-3">
                            <div className="flex items-center gap-2.5 min-w-0">
                              <DoctorAvatar src={doc.avatar} name={doc.name} className="h-10 w-10" />
                              <div className="min-w-0">
                                <div className="flex items-center gap-1.5">
                                  <h4 className="text-xs font-bold text-slate-800 truncate">{doc.name}</h4>
                                  <span className="inline-flex items-center gap-0.5 text-[9px] font-bold text-teal-800 bg-teal-50 border border-teal-200/80 px-1.5 py-0.2 rounded shrink-0">
                                    <Award size={10} /> {doc.experienceYears || 10}+ năm KN
                                  </span>
                                </div>
                                <SpecialtyBadge labels={doc.specialtyLabels} className="mt-1" />
                                {isDentistRecommendedForReason(doc, selectedService) && (
                                  <span className="inline-flex items-center gap-1 mt-1 rounded-full bg-amber-50 px-2 py-0.5 text-[10px] font-semibold text-amber-700 border border-amber-200">
                                    <Sparkles size={12} />
                                    Gợi ý theo lý do khám
                                  </span>
                                )}
                                <div className="flex items-center gap-1.5 mt-0.5 text-[11px]">
                                  <span className="inline-flex items-center gap-0.5 text-amber-500 font-bold">
                                    <Star className="h-3 w-3 fill-amber-400 text-amber-400" />
                                    {typeof doc.rating === 'number' ? doc.rating.toFixed(1) : doc.rating || '5.0'}
                                  </span>
                                  <span className="text-slate-400">({doc.reviewCount || 100} đánh giá)</span>
                                </div>
                              </div>
                            </div>

                            <button
                              type="button"
                              onClick={() => setSelectedDentist(doc)}
                              className={`px-3 py-1 rounded-md text-xs font-semibold transition-all cursor-pointer shrink-0 ${isSelected
                                ? 'bg-teal-700 text-white shadow-2xs font-bold'
                                : 'bg-slate-100 text-slate-700 hover:bg-teal-50 hover:text-teal-700'
                                }`}
                            >
                              {isSelected ? 'Đã chọn' : 'Chọn'}
                            </button>
                          </div>

                          {/* Khung giờ rảnh trong ngày của bác sĩ */}
                          <div className="pt-1.5 border-t border-slate-100 flex flex-wrap items-center gap-1.5">
                            <span className="inline-flex items-center gap-1 text-[10px] font-bold text-slate-500 mr-0.5">
                              <Clock className="h-3 w-3 text-teal-700" />
                              Giờ trống:
                            </span>
                            {avail.loading || loadingDentistSchedules ? (
                              <span className="text-[10px] text-slate-400 italic">Đang kiểm tra...</span>
                            ) : avail.totalFutureSlots === 0 ? (
                              <span className="text-[10px] font-semibold text-slate-500 bg-slate-100 px-2 py-0.5 rounded">
                                Hết giờ làm việc hôm nay
                              </span>
                            ) : avail.freeSlots.length === 0 ? (
                              <span className="text-[10px] font-semibold text-rose-700 bg-rose-50 border border-rose-200 px-2 py-0.5 rounded">
                                Đã kín lịch ngày {formatShortDateVI(selectedDate)}
                              </span>
                            ) : (
                              <>
                                <span
                                  className={`text-[10px] font-bold px-1.5 py-0.5 rounded border ${
                                    avail.freeSlots.length <= 3
                                      ? 'text-amber-800 bg-amber-50 border-amber-200'
                                      : 'text-emerald-800 bg-emerald-50 border-emerald-200'
                                  }`}
                                >
                                  {avail.freeSlots.length}/{avail.totalFutureSlots} trống
                                </span>
                                {avail.freeSlots.map((slot) => (
                                  <span
                                    key={slot}
                                    className="px-1.5 py-0.5 rounded text-[10px] font-bold border bg-white text-teal-800 border-teal-200 select-none"
                                  >
                                    {slot}
                                  </span>
                                ))}
                              </>
                            )}
                          </div>
                        </div>
                      );
                    })
                  )}
                </div>
              </div>
            </div>
          )}

          {/* ================= STEP 3: CHỌN THỜI GIAN KHÁM ================= */}
          {step === 3 && (
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-3.5 animate-in fade-in duration-150">
              {/* Cột 1: Chọn ngày khám */}
              <div className="lg:col-span-5 bg-white p-3.5 rounded-lg border border-slate-200 shadow-2xs space-y-2.5">
                <div className="flex items-center justify-between pb-1.5 border-b border-slate-100">
                  <h3 className="text-xs font-bold text-slate-800">Chọn ngày khám</h3>
                  <div className="flex items-center gap-1">
                    <button
                      type="button"
                      disabled={isPrevMonthDisabled}
                      onClick={() => {
                        if (isPrevMonthDisabled) return;
                        setCalendarMonth(new Date(calendarMonth.getFullYear(), calendarMonth.getMonth() - 1, 1));
                      }}
                      className={`p-1 rounded-md transition-colors ${isPrevMonthDisabled
                        ? 'text-slate-300 cursor-not-allowed'
                        : 'text-slate-500 hover:bg-slate-100 hover:text-slate-800 cursor-pointer'
                        }`}
                      title={isPrevMonthDisabled ? 'Không thể quay về tháng đã qua' : 'Tháng trước'}
                    >
                      <ChevronLeft className="h-3.5 w-3.5" />
                    </button>
                    <span className="text-xs font-bold text-slate-800 min-w-[85px] text-center">
                      Tháng {calendarMonth.getMonth() + 1}/{calendarMonth.getFullYear()}
                    </span>
                    <button
                      type="button"
                      onClick={() =>
                        setCalendarMonth(new Date(calendarMonth.getFullYear(), calendarMonth.getMonth() + 1, 1))
                      }
                      className="p-1 rounded-md text-slate-500 hover:bg-slate-100 hover:text-slate-800 cursor-pointer"
                      title="Tháng sau"
                    >
                      <ChevronRight className="h-3.5 w-3.5" />
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        const now = new Date();
                        setCalendarMonth(new Date(now.getFullYear(), now.getMonth(), 1));
                        setSelectedDate(formatYMD(now));
                      }}
                      className="px-1.5 py-0.5 text-[10px] font-bold text-teal-700 hover:bg-teal-50 rounded-sm border border-teal-700/30 cursor-pointer transition-colors"
                    >
                      Hôm nay
                    </button>
                  </div>
                </div>

                {/* Day of Week Header */}
                <div className="grid grid-cols-7 text-center text-[10px] font-bold text-slate-400">
                  <span>T2</span>
                  <span>T3</span>
                  <span>T4</span>
                  <span>T5</span>
                  <span>T6</span>
                  <span>T7</span>
                  <span>CN</span>
                </div>

                {/* Days Grid */}
                <div className="grid grid-cols-7 gap-1">
                  {calendarDays.map((dayItem, idx) => {
                    const isPast = dayItem.dateString < todayStr;
                    const isToday = dayItem.dateString === todayStr;
                    const isSelected = selectedDate === dayItem.dateString;
                    return (
                      <button
                        key={idx}
                        type="button"
                        disabled={isPast}
                        title={isPast ? 'Không thể chọn ngày đã qua' : dayItem.dateString}
                        onClick={() => {
                          if (isPast) return;
                          if (dayItem.dateString) {
                            setSelectedDate(dayItem.dateString);
                            if (!dayItem.isCurrentMonth) {
                              setCalendarMonth(new Date(dayItem.date.getFullYear(), dayItem.date.getMonth(), 1));
                            }
                          }
                        }}
                        className={`relative h-7.5 rounded-md flex flex-col items-center justify-center text-xs font-bold transition-all ${isPast
                          ? 'text-slate-300 bg-slate-50/70 line-through cursor-not-allowed'
                          : isSelected
                            ? 'bg-teal-700 text-white shadow-2xs scale-105 z-10 cursor-pointer'
                            : isToday
                              ? 'text-teal-800 bg-teal-50/70 ring-1 ring-teal-500/40 hover:bg-teal-100 cursor-pointer'
                              : dayItem.isCurrentMonth
                                ? 'text-slate-800 hover:bg-teal-50 hover:text-teal-700 cursor-pointer'
                                : 'text-slate-400 hover:bg-slate-100 hover:text-slate-600 cursor-pointer'
                          }`}
                      >
                        <span>{dayItem.dayNumber || dayItem.date.getDate()}</span>
                      </button>
                    );
                  })}
                </div>

                {/* Input chọn ngày trực tiếp */}
                <div className="pt-2 border-t border-slate-100 flex items-center justify-between gap-2">
                  <label className="text-[11px] font-bold text-slate-700 flex items-center gap-1 shrink-0">
                    <Calendar className="h-3.5 w-3.5 text-teal-700" />
                    Ngày hẹn khám:
                  </label>
                  <input
                    type="date"
                    min={todayStr}
                    value={selectedDate}
                    onChange={(e) => {
                      const val = e.target.value;
                      if (!val) return;
                      if (val < todayStr) {
                        toast.error('Không thể chọn ngày đã qua!');
                        return;
                      }
                      setSelectedDate(val);
                      const parts = val.split('-');
                      if (parts.length === 3) {
                        setCalendarMonth(new Date(Number(parts[0]), Number(parts[1]) - 1, 1));
                      }
                    }}
                    className="flex-1 max-w-[155px] px-2 py-1 text-xs font-bold text-slate-800 bg-slate-50 hover:bg-white border border-slate-200 focus:border-teal-700 focus:bg-white rounded-md focus:outline-none focus:ring-1 focus:ring-teal-700 cursor-pointer"
                  />
                </div>
              </div>

              {/* Cột 2: Chọn khung giờ */}
              <div className="lg:col-span-4 bg-white p-3.5 rounded-lg border border-slate-200 shadow-2xs space-y-2.5">
                <div className="flex items-center justify-between pb-1.5 border-b border-slate-100">
                  <div>
                    <h3 className="text-xs font-bold text-slate-800">Khung giờ khám</h3>
                    {loadingSlots ? (
                      <span className="text-[10px] text-teal-600 italic">Đang kiểm tra lịch trống...</span>
                    ) : visibleAllSlots.length === 0 ? (
                      <span className="text-[10px] text-rose-600 font-medium">Đã hết giờ khám hôm nay</span>
                    ) : (
                      <span className="text-[10px] font-medium">
                        <span className="text-emerald-600 font-semibold">
                          Còn {availableFreeSlots.length} giờ trống
                        </span>
                        {bookedVisibleCount > 0 && (
                          <span className="text-amber-600"> • {bookedVisibleCount} đã kín</span>
                        )}
                      </span>
                    )}
                  </div>
                  <span className="text-[11px] font-extrabold text-teal-800 bg-teal-50 px-2 py-0.5 rounded-md border border-teal-700/20">
                    {selectedTime || '--:--'}
                  </span>
                </div>

                {/* Chú thích trạng thái khung giờ */}
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[10px] text-slate-500">
                  <span className="inline-flex items-center gap-1">
                    <span className="h-2.5 w-2.5 rounded-xs bg-slate-50 border border-slate-300" />
                    Trống
                  </span>
                  <span className="inline-flex items-center gap-1">
                    <span className="h-2.5 w-2.5 rounded-xs bg-amber-100 border border-amber-300" />
                    Đã đặt
                  </span>
                  <span className="inline-flex items-center gap-1">
                    <span className="h-2.5 w-2.5 rounded-xs bg-teal-700" />
                    Đang chọn
                  </span>
                  {isSelectedDateToday && (
                    <span className="text-slate-400 italic ml-auto">
                      Đã ẩn giờ qua ({currentTimeHM})
                    </span>
                  )}
                </div>

                <div className="space-y-2 overflow-y-auto pr-1 max-h-[330px]">
                  {visibleAllSlots.length === 0 ? (
                    <div className="p-4 rounded-lg bg-slate-50 border border-slate-200 text-center space-y-1">
                      <Clock className="h-5 w-5 text-slate-400 mx-auto" />
                      <p className="text-xs font-bold text-slate-700">
                        Đã hết khung giờ khám trong hôm nay
                      </p>
                      <p className="text-[11px] text-slate-500">
                        Các khung giờ trước {currentTimeHM} đã bị ẩn. Vui lòng chọn ngày khác.
                      </p>
                    </div>
                  ) : (
                    <>
                      {/* Buổi sáng */}
                      {visibleMorningSlots.length > 0 && (
                        <div>
                          <div className="flex items-center justify-between text-[11px] font-bold text-slate-700 mb-1">
                            <span className="flex items-center gap-1">
                              <Clock className="h-3 w-3 text-teal-700" />
                              Sáng (08:00 - 11:30)
                            </span>
                            <span className="text-[10px] font-semibold text-emerald-700">
                              {visibleMorningSlots.filter((t) => !bookedTimes.includes(t)).length} trống
                            </span>
                          </div>
                          <div className="grid grid-cols-4 gap-1">
                            {visibleMorningSlots.map((time) => {
                              const isSelected = selectedTime === time;
                              const isBooked = bookedTimes.includes(time);
                              return (
                                <button
                                  key={time}
                                  type="button"
                                  disabled={isBooked}
                                  title={isBooked ? 'Bác sĩ đã có lịch khám vào khung giờ này' : `Chọn giờ ${time}`}
                                  onClick={() => !isBooked && setSelectedTime(time)}
                                  className={`relative py-1.5 rounded-md text-xs font-semibold transition-all ${
                                    isBooked
                                      ? 'bg-amber-100 text-amber-800 border border-amber-300 line-through cursor-not-allowed'
                                      : isSelected
                                      ? 'bg-teal-700 text-white shadow-2xs font-bold cursor-pointer'
                                      : 'bg-slate-50 hover:bg-teal-50 hover:text-teal-700 text-slate-700 border border-slate-200 cursor-pointer'
                                  }`}
                                >
                                  {time}
                                  {isBooked && (
                                    <span className="absolute -top-0.5 -right-0.5 h-2 w-2 rounded-full bg-rose-500 ring-1 ring-white" />
                                  )}
                                </button>
                              );
                            })}
                          </div>
                        </div>
                      )}

                      {/* Buổi chiều */}
                      {visibleAfternoonSlots.length > 0 && (
                        <div>
                          <div className="flex items-center justify-between text-[11px] font-bold text-slate-700 mb-1">
                            <span className="flex items-center gap-1">
                              <Clock className="h-3 w-3 text-amber-500" />
                              Chiều (13:30 - 17:00)
                            </span>
                            <span className="text-[10px] font-semibold text-emerald-700">
                              {visibleAfternoonSlots.filter((t) => !bookedTimes.includes(t)).length} trống
                            </span>
                          </div>
                          <div className="grid grid-cols-4 gap-1">
                            {visibleAfternoonSlots.map((time) => {
                              const isSelected = selectedTime === time;
                              const isBooked = bookedTimes.includes(time);
                              return (
                                <button
                                  key={time}
                                  type="button"
                                  disabled={isBooked}
                                  title={isBooked ? 'Bác sĩ đã có lịch khám vào khung giờ này' : `Chọn giờ ${time}`}
                                  onClick={() => !isBooked && setSelectedTime(time)}
                                  className={`relative py-1.5 rounded-md text-xs font-semibold transition-all ${
                                    isBooked
                                      ? 'bg-amber-100 text-amber-800 border border-amber-300 line-through cursor-not-allowed'
                                      : isSelected
                                      ? 'bg-teal-700 text-white shadow-2xs font-bold cursor-pointer'
                                      : 'bg-slate-50 hover:bg-teal-50 hover:text-teal-700 text-slate-700 border border-slate-200 cursor-pointer'
                                  }`}
                                >
                                  {time}
                                  {isBooked && (
                                    <span className="absolute -top-0.5 -right-0.5 h-2 w-2 rounded-full bg-rose-500 ring-1 ring-white" />
                                  )}
                                </button>
                              );
                            })}
                          </div>
                        </div>
                      )}

                      {/* Buổi tối */}
                      {visibleEveningSlots.length > 0 && (
                        <div>
                          <div className="flex items-center justify-between text-[11px] font-bold text-slate-700 mb-1">
                            <span className="flex items-center gap-1">
                              <Clock className="h-3 w-3 text-indigo-500" />
                              Tối (17:30 - 20:00)
                            </span>
                            <span className="text-[10px] font-semibold text-emerald-700">
                              {visibleEveningSlots.filter((t) => !bookedTimes.includes(t)).length} trống
                            </span>
                          </div>
                          <div className="grid grid-cols-3 gap-1">
                            {visibleEveningSlots.map((time) => {
                              const isSelected = selectedTime === time;
                              const isBooked = bookedTimes.includes(time);
                              return (
                                <button
                                  key={time}
                                  type="button"
                                  disabled={isBooked}
                                  title={isBooked ? 'Bác sĩ đã có lịch khám vào khung giờ này' : `Chọn giờ ${time}`}
                                  onClick={() => !isBooked && setSelectedTime(time)}
                                  className={`relative py-1.5 rounded-md text-xs font-semibold transition-all ${
                                    isBooked
                                      ? 'bg-amber-100 text-amber-800 border border-amber-300 line-through cursor-not-allowed'
                                      : isSelected
                                      ? 'bg-teal-700 text-white shadow-2xs font-bold cursor-pointer'
                                      : 'bg-slate-50 hover:bg-teal-50 hover:text-teal-700 text-slate-700 border border-slate-200 cursor-pointer'
                                  }`}
                                >
                                  {time}
                                  {isBooked && (
                                    <span className="absolute -top-0.5 -right-0.5 h-2 w-2 rounded-full bg-rose-500 ring-1 ring-white" />
                                  )}
                                </button>
                              );
                            })}
                          </div>
                        </div>
                      )}
                    </>
                  )}

                  {/* Nhập giờ tùy ý (ẩn các giờ/phút đã qua trong ngày) */}
                  {selectableTimeOptions.hours.length > 0 && (() => {
                    const [curH = '', curM = ''] = (selectedTime || '').split(':');
                    const activeHour = selectableTimeOptions.hours.includes(curH)
                      ? curH
                      : selectableTimeOptions.hours[0];
                    const minuteOptions = selectableTimeOptions.getMinutesForHour(activeHour);
                    const activeMinute = minuteOptions.includes(curM) ? curM : minuteOptions[0] || '';
                    return (
                      <div className="pt-2 border-t border-slate-100">
                        <label className="block text-[11px] font-bold text-slate-700 mb-1 flex items-center justify-between">
                          <span className="flex items-center gap-1">
                            <Clock className="h-3 w-3 text-teal-700" />
                            Hoặc chọn giờ khám (08:00 - 20:00):
                          </span>
                        </label>
                        <div className="flex items-center gap-1.5">
                          <select
                            aria-label="Chọn giờ khám"
                            value={activeHour}
                            onChange={(e) => {
                              const nextHour = e.target.value;
                              const nextMinutes = selectableTimeOptions.getMinutesForHour(nextHour);
                              const nextMin = nextMinutes.includes(activeMinute)
                                ? activeMinute
                                : nextMinutes[0];
                              if (nextMin !== undefined) {
                                handleCustomTimeChange(`${nextHour}:${nextMin}`);
                              }
                            }}
                            className="flex-1 px-2 py-1 rounded-md border border-slate-300 text-xs font-bold text-slate-800 bg-white focus:outline-none focus:ring-1 focus:ring-teal-700 focus:border-teal-700 cursor-pointer"
                          >
                            {selectableTimeOptions.hours.map((h) => (
                              <option key={h} value={h}>
                                {h} giờ
                              </option>
                            ))}
                          </select>
                          <span className="text-slate-400 font-bold">:</span>
                          <select
                            aria-label="Chọn phút khám"
                            value={activeMinute}
                            onChange={(e) => {
                              handleCustomTimeChange(`${activeHour}:${e.target.value}`);
                            }}
                            className="flex-1 px-2 py-1 rounded-md border border-slate-300 text-xs font-bold text-slate-800 bg-white focus:outline-none focus:ring-1 focus:ring-teal-700 focus:border-teal-700 cursor-pointer"
                          >
                            {minuteOptions.map((m) => (
                              <option key={m} value={m}>
                                {m} phút
                              </option>
                            ))}
                          </select>
                          <span className="text-xs font-extrabold text-teal-800 px-2 py-1 bg-teal-50 rounded-md border border-teal-700/20">
                            {selectedTime || '--:--'}
                          </span>
                        </div>
                      </div>
                    );
                  })()}
                </div>
              </div>

              {/* Cột 3: Tóm tắt thông tin đã chọn */}
              <div className="lg:col-span-3 bg-gradient-to-br from-teal-50/80 to-emerald-50/50 p-3.5 rounded-lg border border-teal-700/20 shadow-2xs flex flex-col justify-between space-y-2.5">
                <div>
                  <h3 className="text-xs font-bold text-teal-900 pb-1.5 border-b border-teal-700/20">
                    Thông tin ca khám
                  </h3>

                  <div className="space-y-2 mt-2 text-xs">
                    {/* Lý do khám */}
                    <div className="flex items-start gap-2">
                      <div className="h-5.5 w-5.5 rounded bg-teal-700 text-white flex items-center justify-center shrink-0 mt-0.5">
                        <Check className="h-3 w-3" />
                      </div>
                      <div className="min-w-0">
                        <p className="text-[10px] text-slate-400 font-semibold uppercase">Lý do khám</p>
                        <p className="font-bold text-slate-800 line-clamp-1">{selectedService?.serviceName}</p>
                        <p className="text-[11px] text-teal-800 font-semibold">{selectedService?.estimatedDuration} phút</p>
                      </div>
                    </div>

                    {/* Chi nhánh */}
                    <div className="flex items-start gap-2">
                      <div className="h-5.5 w-5.5 rounded bg-teal-700 text-white flex items-center justify-center shrink-0 mt-0.5">
                        <Building className="h-3 w-3" />
                      </div>
                      <div className="min-w-0">
                        <p className="text-[10px] text-slate-400 font-semibold uppercase">Chi nhánh</p>
                        <p className="font-bold text-slate-800 truncate">{selectedBranch?.branchName}</p>
                        <p className="text-[11px] text-slate-500 line-clamp-1">{selectedBranch?.address}</p>
                      </div>
                    </div>

                    {/* Bác sĩ */}
                    <div className="flex items-start gap-2">
                      <div className="h-5.5 w-5.5 rounded bg-teal-700 text-white flex items-center justify-center shrink-0 mt-0.5">
                        <User className="h-3 w-3" />
                      </div>
                      <div className="min-w-0">
                        <p className="text-[10px] text-slate-400 font-semibold uppercase">Bác sĩ</p>
                        <p className="font-bold text-slate-800 truncate">{selectedDentist?.name}</p>
                        <p className="text-[11px] text-slate-500 truncate">{selectedDentist?.specialization}</p>
                      </div>
                    </div>

                    {/* Ngày giờ */}
                    <div className="flex items-start gap-2">
                      <div className="h-5.5 w-5.5 rounded bg-teal-700 text-white flex items-center justify-center shrink-0 mt-0.5">
                        <Calendar className="h-3 w-3" />
                      </div>
                      <div className="min-w-0">
                        <p className="text-[10px] text-slate-400 font-semibold uppercase">Thời gian</p>
                        <p className="font-bold text-slate-800">{formattedSelectedDate}</p>
                        <p className="text-[11px] font-extrabold text-teal-800">{selectedTime}</p>
                      </div>
                    </div>
                  </div>
                </div>

                <div className="p-1.5 rounded-md bg-white/80 border border-teal-700/20 text-[10px] text-slate-500 text-center font-medium">
                  Hệ thống tự động nhắc lịch hẹn qua SMS / Thông báo
                </div>
              </div>
            </div>
          )}

          {/* ================= STEP 4: THÔNG TIN BỆNH NHÂN & XÁC NHẬN ================= */}
          {/* ĐÃ BỎ: Ngày / Năm sinh, Phòng khám xếp lịch, và Mức độ ưu tiên */}
          {step === 4 && (
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-3.5 animate-in fade-in duration-150">
              {/* Cột trái: Tóm tắt thông tin phiếu hẹn */}
              <div className="lg:col-span-5 bg-white p-3.5 rounded-lg border border-slate-200 shadow-2xs space-y-3">
                <div className="flex items-center justify-between pb-2 border-b border-slate-100">
                  <h3 className="text-xs font-bold uppercase tracking-wider text-slate-700">Thông tin ca khám</h3>
                  <button
                    type="button"
                    onClick={() => setStep(1)}
                    className="inline-flex items-center gap-1 text-xs font-semibold text-teal-700 hover:text-teal-800 cursor-pointer"
                  >
                    <Edit3 className="h-3 w-3" />
                    Đổi bước 1
                  </button>
                </div>

                <div className="space-y-2.5 text-xs">
                  {/* Service item */}
                  <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex items-center justify-between gap-2.5">
                    <div className="flex items-center gap-2 min-w-0">
                      <DentalToothIcon className="w-8 h-8 rounded-md shrink-0" />
                      <div className="min-w-0">
                        <p className="font-bold text-slate-800 truncate">{selectedService?.serviceName}</p>
                        <p className="text-[11px] text-slate-500 mt-0.5">Thời lượng: ~{selectedService?.estimatedDuration} phút</p>
                      </div>
                    </div>
                    <span className="text-[10px] font-semibold text-teal-800 bg-teal-50 px-2 py-0.5 rounded border border-teal-200 shrink-0">
                      {selectedService?.categoryLabel || 'Lý do khám'}
                    </span>
                  </div>

                  {/* Branch item */}
                  <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex items-center gap-2.5">
                    <img
                      src={selectedBranch?.image}
                      alt={selectedBranch?.branchName}
                      className="h-9 w-9 rounded-md object-cover shrink-0"
                    />
                    <div className="min-w-0">
                      <p className="font-bold text-slate-800 truncate">{selectedBranch?.branchName}</p>
                      <p className="text-[11px] text-slate-500 truncate mt-0.5">{selectedBranch?.address}</p>
                    </div>
                  </div>

                  {/* Doctor item */}
                  <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex items-center gap-2.5">
                    <DoctorAvatar
                      src={selectedDentist?.avatar}
                      name={selectedDentist?.name}
                      className="h-9 w-9"
                    />
                    <div className="min-w-0">
                      <p className="font-bold text-slate-800 truncate">{selectedDentist?.name}</p>
                      <p className="text-[11px] text-slate-500 truncate mt-0.5">{selectedDentist?.specialization}</p>
                    </div>
                  </div>

                  {/* Date & Time item */}
                  <div className="p-2.5 rounded-md bg-teal-50/80 border border-teal-700/30 flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <Calendar className="h-4 w-4 text-teal-700" />
                      <div>
                        <p className="font-bold text-slate-800">{formattedSelectedDate}</p>
                        <p className="text-[11px] text-teal-800 font-extrabold">{selectedTime}</p>
                      </div>
                    </div>
                    <span className="px-2 py-0.5 rounded bg-teal-700/15 text-teal-800 text-[10px] font-bold">
                      {isEditMode ? 'Cập nhật' : 'Sẵn sàng xếp lịch'}
                    </span>
                  </div>
                </div>
              </div>

              {/* Cột phải: Thông tin bệnh nhân đã nhập (Hiển thị thẻ tổng quan có sẵn thông tin đã nhập từ Bước 1) & Ghi chú */}
              <div className="lg:col-span-7 space-y-3">
                {/* Thông tin bệnh nhân đã nhập từ bước 1 */}
                <div className="bg-white p-3.5 rounded-lg border border-slate-200 shadow-2xs space-y-3">
                  <div className="flex items-center justify-between pb-2 border-b border-slate-100">
                    <div className="flex items-center gap-1.5">
                      <div className="h-5.5 w-5.5 rounded bg-teal-50 text-teal-700 flex items-center justify-center">
                        <User size={13} />
                      </div>
                      <h3 className="text-xs font-bold uppercase tracking-wider text-slate-800">
                        Thông tin bệnh nhân
                      </h3>
                    </div>
                    <button
                      type="button"
                      onClick={() => setStep(1)}
                      className="inline-flex items-center gap-1 text-xs font-semibold text-teal-700 hover:text-teal-800 cursor-pointer"
                    >
                      <Edit3 className="h-3 w-3" />
                      Chỉnh sửa
                    </button>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5 text-xs">
                    {/* Họ và tên */}
                    <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex flex-col justify-between">
                      <span className="flex items-center gap-1 text-[10px] text-slate-400 font-medium">
                        <User size={12} className="text-teal-700" />
                        Họ và tên bệnh nhân
                      </span>
                      <p className="font-bold text-slate-900 mt-0.5 truncate text-xs sm:text-[13px]">
                        {patientInfo.fullName || 'Chưa cung cấp'}
                      </p>
                    </div>

                    {/* Số điện thoại */}
                    <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex flex-col justify-between">
                      <span className="flex items-center gap-1 text-[10px] text-slate-400 font-medium">
                        <Phone size={12} className="text-teal-700" />
                        Số điện thoại
                      </span>
                      <div className="flex items-center gap-1.5 mt-0.5">
                        <p className="font-bold text-slate-900 text-xs sm:text-[13px]">{patientInfo.phone || 'Chưa cung cấp'}</p>
                        {patientInfo.phone && (
                          <span className="px-1.5 py-0.2 rounded text-[9px] font-semibold bg-emerald-50 text-emerald-700 border border-emerald-200">
                            Hợp lệ
                          </span>
                        )}
                      </div>
                    </div>

                    {/* Email nhận lịch hẹn */}
                    <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex flex-col justify-between">
                      <span className="flex items-center gap-1 text-[10px] text-slate-400 font-medium">
                        <Mail size={12} className="text-teal-700" />
                        Email nhận lịch hẹn
                      </span>
                      <p className="font-bold text-slate-900 mt-0.5 truncate text-xs sm:text-[13px]" title={patientInfo.email}>
                        {patientInfo.email || 'Chưa cung cấp'}
                      </p>
                    </div>

                    {/* Giới tính */}
                    <div className="p-2.5 rounded-md bg-slate-50 border border-slate-100 flex items-center justify-between">
                      <span className="text-[10px] text-slate-400 font-medium">Giới tính</span>
                      <span className="px-2 py-0.5 rounded text-[11px] font-bold bg-white text-slate-700 border border-slate-200">
                        {patientInfo.gender || 'Nam'}
                      </span>
                    </div>

                    {/* Chi nhánh tiếp nhận */}
                    <div className="sm:col-span-2 p-2.5 rounded-md bg-teal-50/70 border border-teal-200/80 flex items-center gap-2">
                      <Building size={14} className="text-teal-700 shrink-0" />
                      <div className="min-w-0">
                        <span className="text-[10px] text-teal-800 font-semibold block uppercase">Cơ sở tiếp nhận khám</span>
                        <p className="font-bold text-teal-950 truncate text-[11px]">{selectedBranch?.branchName || 'Chi nhánh Crown Dental'}</p>
                      </div>
                    </div>
                  </div>
                </div>

                {/* Ghi chú đón tiếp & Dặn dò */}
                <div className="bg-white p-3.5 rounded-lg border border-slate-200 shadow-2xs space-y-2">
                  <div className="flex items-center justify-between pb-1.5 border-b border-slate-100">
                    <div className="flex items-center gap-1.5">
                      <div className="h-5 w-5 rounded bg-teal-50 text-teal-700 flex items-center justify-center">
                        <FileText size={12} />
                      </div>
                      <h3 className="text-xs font-bold uppercase tracking-wider text-slate-800">
                        Ghi chú đón tiếp & Tình trạng răng miệng
                      </h3>
                    </div>
                  </div>

                  <textarea
                    rows={3}
                    value={appointmentNotes}
                    onChange={(e) => setAppointmentNotes(e.target.value)}
                    placeholder="Nhập ghi chú yêu cầu của bệnh nhân hoặc lưu ý dặn dò khi tiếp đón..."
                    className="w-full p-2.5 rounded-md border border-slate-300 text-xs font-medium text-slate-800 focus:outline-none focus:ring-1 focus:ring-teal-700 focus:border-teal-700"
                  />
                </div>
              </div>
            </div>
          )}
        </div>

        {/* Modal Bottom Action Bar */}
        <div className="px-5 py-3 bg-white border-t border-slate-200 flex items-center justify-between shrink-0 shadow-xs">
          {step > 1 ? (
            <button
              type="button"
              onClick={() => setStep(step - 1)}
              className="inline-flex items-center gap-1 px-3.5 py-1.5 rounded-lg border border-slate-300 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition-colors cursor-pointer"
            >
              <ChevronLeft className="h-3.5 w-3.5" />
              Quay lại
            </button>
          ) : (
            <button
              type="button"
              onClick={onClose}
              className="inline-flex items-center gap-1 px-3.5 py-1.5 rounded-lg border border-slate-300 text-xs font-semibold text-slate-700 hover:bg-slate-50 transition-colors cursor-pointer"
            >
              Hủy / Đóng
            </button>
          )}

          {step < 4 ? (
            <button
              type="button"
              onClick={() => {
                if (step === 1) {
                  if (Object.keys(patientErrors).length > 0) {
                    setPatientTouched({ fullName: true, phone: true, email: true });
                    toast.error(Object.values(patientErrors)[0]);
                    return;
                  }
                  if (!selectedService) {
                    toast.error('Vui lòng chọn 1 lý do khám bệnh!');
                    return;
                  }
                }
                if (step === 2 && (!selectedBranch || !selectedDentist)) {
                  toast.error('Vui lòng chọn chi nhánh và bác sĩ!');
                  return;
                }
                if (step === 3) {
                  if (!selectedDate || !selectedTime) {
                    toast.error('Vui lòng chọn ngày và giờ hẹn khám!');
                    return;
                  }
                  if (isPastTimeSlot(selectedDate, selectedTime, new Date())) {
                    toast.error('Khung giờ này đã qua so với giờ hiện tại, vui lòng chọn giờ khác!');
                    return;
                  }
                  if (bookedTimes.includes(selectedTime)) {
                    toast.error('Khung giờ này đã có lịch của bác sĩ, vui lòng chọn giờ khác!');
                    return;
                  }
                }
                setStep(step + 1);
              }}
              className="inline-flex items-center gap-1.5 px-4.5 py-1.5 rounded-lg bg-teal-700 hover:bg-teal-800 text-white text-xs font-bold shadow-2xs transition-colors cursor-pointer"
            >
              Tiếp tục
              <ArrowRight className="h-3.5 w-3.5" />
            </button>
          ) : (
            <button
              type="button"
              disabled={submitting}
              onClick={handleSubmit}
              className="inline-flex items-center gap-1.5 px-5 py-1.5 rounded-lg bg-teal-700 hover:bg-teal-800 disabled:bg-teal-700/50 text-white text-xs font-bold shadow-2xs transition-colors cursor-pointer"
            >
              {submitting ? (
                <>
                  <div className="h-3.5 w-3.5 border-2 border-white border-t-transparent rounded-full animate-spin" />
                  Đang xử lý...
                </>
              ) : (
                <>
                  <CalendarCheck className="h-3.5 w-3.5" />
                  {isEditMode ? 'Xác Nhận Đổi Lịch Hẹn' : 'Xác Nhận Tạo Lịch Hẹn'}
                </>
              )}
            </button>
          )}
        </div>
      </div>
    </div >
  );
}
