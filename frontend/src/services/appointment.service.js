import api from './axios';

// Get all appointments with optional filters (dentistId, date, status)
export const getAppointments = async (params = {}) => {
  const response = await api.get('/appointments', { params });
  return response.data;
};

// Get appointments for employee's branch by day (optional date: YYYY-MM-DD)
export const getAppointmentsByDay = async (date, phone) => {
  const params = { ...(date ? { date } : {}), ...(phone ? { phone } : {}) };
  const response = await api.get('/appointments/day', { params });
  return response.data;
};

export const searchAppointmentsByPhone = async (phone) => {
  const response = await api.get('/appointments/search', { params: { phone } });
  return response.data;
};

// Get appointments for employee's branch by week (optional date: YYYY-MM-DD)
export const getAppointmentsByWeek = async (date) => {
  const params = date ? { date } : {};
  const response = await api.get('/appointments/week', { params });
  return response.data;
};

// Create new appointment (nội bộ nhân viên / bệnh nhân)
export const createAppointment = async (data) => {
  const response = await api.post('/appointments', data);
  return response.data;
};

// Đặt lịch hẹn công khai (khách vãng lai từ trang Promotions/Contact)
export const createPublicAppointment = async (data) => {
  const response = await api.post('/public/appointments', data);
  return response.data;
};

// Get appointments for a specific patient
export const getAppointmentsByPatient = async (patientId) => {
  const response = await api.get(`/appointments/patient/${patientId}`);
  return response.data;
};

// Get all examination rooms
export const getRooms = async (branchId) => {
  const response = await api.get('/appointments/rooms', { params: { branchId: branchId || undefined } });
  return response.data;
};

// Create a new room
export const createRoom = async (roomData) => {
  const response = await api.post('/appointments/rooms', roomData);
  return response.data?.data || response.data;
};

// Update an existing room
export const updateRoom = async (id, roomData) => {
  const response = await api.put(`/appointments/rooms/${id}`, roomData);
  return response.data?.data || response.data;
};

// Delete a room
export const deleteRoom = async (id) => {
  const response = await api.delete(`/appointments/rooms/${id}`);
  return response.data;
};

// Get appointments for a specific dentist
export const getDentistAppointments = async (dentistId) => {
  const response = await api.get(`/appointments/dentist/${dentistId}`);
  return response.data;
};

// Get appointments for logged in dentist user
export const getMyAppointments = async (date) => {
  const response = await api.get('/appointments/my-appointments', { params: { date } });
  return response.data;
};

// Cập nhật thông tin và trạng thái lịch hẹn qua PUT /appointments/{id}
export const updateAppointment = async (id, data) => {
  const response = await api.put(`/appointments/${id}`, data);
  return response.data;
};

// Update clinical exam & medical notes for appointment
export const updateClinicalExam = async (id, data) => {
  const response = await api.put(`/appointments/${id}/exam`, data);
  return response.data;
};

// Get appointment by ID
export const getAppointmentById = async (id) => {
  const response = await api.get(`/appointments/${id}`);
  return response.data;
};

// Check dentist appointment slot by date and time
export const checkDentistAppointmentSlot = async (dentistId, appointmentDate, appointmentTime) => {
  const response = await api.get(`/appointments/dentist/${dentistId}/check`, {
    params: {
      appointdate_date: appointmentDate,
      appointtime: appointmentTime,
    },
  });
  return response.data;
};

export const BOOKABLE_SLOT_TIMES = [
  '08:00', '08:30', '09:00', '09:30', '10:00', '10:30', '11:00', '11:30',
  '13:30', '14:00', '14:30', '15:00', '15:30', '16:00', '16:30', '17:00',
  '17:30', '18:00', '18:30', '19:00', '19:30', '20:00',
];

const extractDateYMDFromValue = (val) => {
  if (!val) return '';
  if (Array.isArray(val) && val.length >= 3) {
    return `${val[0]}-${String(val[1]).padStart(2, '0')}-${String(val[2]).padStart(2, '0')}`;
  }
  const str = String(val).trim().replace(' ', 'T');
  const dPart = str.split('T')[0];
  return /^\d{4}-\d{2}-\d{2}$/.test(dPart) ? dPart : '';
};

const extractTimeHMFromValue = (val) => {
  if (!val) return '';
  if (Array.isArray(val) && val.length >= 5) {
    return `${String(val[3]).padStart(2, '0')}:${String(val[4]).padStart(2, '0')}`;
  }
  const str = String(val).trim().replace(' ', 'T');
  const tPart = str.includes('T') ? str.split('T')[1] : str;
  const match = tPart.match(/^(\d{1,2}):(\d{2})/);
  if (!match) return '';
  return `${match[1].padStart(2, '0')}:${match[2]}`;
};

export const extractBookedTimesForDate = (appointments, date, excludeId) => {
  if (!Array.isArray(appointments) || !date) return [];
  const targetDate = String(date).trim().split('T')[0];
  const booked = new Set();

  appointments.forEach((apt) => {
    if (!apt) return;
    if (excludeId && String(apt.id) === String(excludeId)) return;
    const status = String(apt.status || apt.rawStatus || '').toUpperCase();
    if (status === 'CANCELLED' || status === 'REJECTED') return;

    const aptDate =
      extractDateYMDFromValue(apt.appointmentDate) ||
      extractDateYMDFromValue(apt.appointmentTime);
    if (aptDate !== targetDate) return;

    const aptTime = extractTimeHMFromValue(apt.appointmentTime);
    if (aptTime) booked.add(aptTime);
  });

  return Array.from(booked).sort();
};

export const getDentistBookedTimesByDate = async (dentistId, date, excludeId) => {
  if (!dentistId || !date) return [];
  const appointments = await getDentistAppointments(dentistId);
  return extractBookedTimesForDate(appointments, date, excludeId);
};

export const checkInAppointment = async (data) => {
  const response = await api.post('/appointments/check-in', data);
  return response.data;
};
