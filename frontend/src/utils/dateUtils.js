/**
 * Utility functions for date formatting, age calculation and birthday countdowns.
 */

/**
 * Format a date/datetime string or Date object to DD/MM/YYYY
 * @param {string|Date|Array} date
 * @param {string} fallback
 * @returns {string}
 */
export function formatDate(date, fallback = '-') {
    if (!date) return fallback;

    // Handle [YYYY, MM, DD] array from Java LocalDateTime if serialized as array
    if (Array.isArray(date)) {
        const [y, m, d] = date;
        return `${String(d).padStart(2, '0')}/${String(m).padStart(2, '0')}/${y}`;
    }

    // Handle ISO string or "YYYY-MM-DD"
    if (typeof date === 'string') {
        const clean = date.split('T')[0];
        if (clean.includes('-')) {
            const parts = clean.split('-');
            if (parts.length === 3) {
                return `${parts[2].padStart(2, '0')}/${parts[1].padStart(2, '0')}/${parts[0]}`;
            }
        }
    }

    const d = new Date(date);
    if (isNaN(d.getTime())) return fallback;

    const day = String(d.getDate()).padStart(2, '0');
    const month = String(d.getMonth() + 1).padStart(2, '0');
    const year = d.getFullYear();
    return `${day}/${month}/${year}`;
}

/**
 * Format a datetime string to DD/MM/YYYY HH:mm
 * @param {string|Date|Array} date
 * @param {string} fallback
 * @returns {string}
 */
export function formatDateTime(date, fallback = '-') {
    if (!date) return fallback;

    // Handle [YYYY, MM, DD, HH, mm] array from Java LocalDateTime
    if (Array.isArray(date)) {
        const [y, m, d, hh = 0, mm = 0] = date;
        return `${String(d).padStart(2, '0')}/${String(m).padStart(2, '0')}/${y} ${String(hh).padStart(2, '0')}:${String(mm).padStart(2, '0')}`;
    }

    const d = new Date(date);
    if (isNaN(d.getTime())) return fallback;

    const day = String(d.getDate()).padStart(2, '0');
    const month = String(d.getMonth() + 1).padStart(2, '0');
    const year = d.getFullYear();
    const hours = String(d.getHours()).padStart(2, '0');
    const minutes = String(d.getMinutes()).padStart(2, '0');
    return `${day}/${month}/${year} ${hours}:${minutes}`;
}

/**
 * Calculate age from date of birth
 * @param {string|Date|Array} dob
 * @returns {number|null}
 */
export function calculateAge(dob) {
    if (!dob) return null;
    let birthDate;
    if (Array.isArray(dob)) {
        birthDate = new Date(dob[0], dob[1] - 1, dob[2]);
    } else {
        birthDate = new Date(dob);
    }
    if (isNaN(birthDate.getTime())) return null;

    const today = new Date();
    let age = today.getFullYear() - birthDate.getFullYear();
    const m = today.getMonth() - birthDate.getMonth();
    if (m < 0 || (m === 0 && today.getDate() < birthDate.getDate())) {
        age--;
    }
    return age > 0 ? age : 0;
}

/**
 * Calculate days remaining until next birthday
 * @param {string|Date|Array} dob
 * @returns {number|null}
 */
export function calculateDaysUntilBirthday(dob) {
    if (!dob) return null;
    let birthDate;
    if (Array.isArray(dob)) {
        birthDate = new Date(dob[0], dob[1] - 1, dob[2]);
    } else {
        birthDate = new Date(dob);
    }
    if (isNaN(birthDate.getTime())) return null;

    const today = new Date();
    today.setHours(0, 0, 0, 0);

    const nextBday = new Date(today.getFullYear(), birthDate.getMonth(), birthDate.getDate());
    nextBday.setHours(0, 0, 0, 0);

    if (nextBday < today) {
        nextBday.setFullYear(today.getFullYear() + 1);
    }

    const diffTime = nextBday.getTime() - today.getTime();
    return Math.ceil(diffTime / (1000 * 60 * 60 * 24));
}

/**
 * Format a Date object into local YYYY-MM-DD (avoids UTC off-by-one shift).
 * @param {Date} [date=new Date()]
 * @returns {string}
 */
export function formatLocalYMD(date = new Date()) {
    const d = date instanceof Date ? date : new Date(date);
    if (isNaN(d.getTime())) return '';
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
}

/**
 * Return local today's date string in YYYY-MM-DD format.
 * @returns {string}
 */
export function getTodayYMD() {
    return formatLocalYMD(new Date());
}

/**
 * Return local today's start datetime string in YYYY-MM-DDT00:00 format
 * (suitable for datetime-local min attribute to block past dates).
 * @returns {string}
 */
export function getTodayDateTimeLocalMin() {
    return `${getTodayYMD()}T00:00`;
}

/**
 * Check whether a YYYY-MM-DD (or ISO) date string is strictly before local today.
 * @param {string} dateStr
 * @returns {boolean}
 */
export function isPastDateYMD(dateStr) {
    if (!dateStr) return false;
    const clean = String(dateStr).trim().split('T')[0];
    if (!/^\d{4}-\d{2}-\d{2}$/.test(clean)) return false;
    return clean < getTodayYMD();
}

/**
 * Return local current time in HH:mm format.
 * @param {Date} [now=new Date()]
 * @returns {string}
 */
export function getCurrentTimeHM(now = new Date()) {
    const h = String(now.getHours()).padStart(2, '0');
    const m = String(now.getMinutes()).padStart(2, '0');
    return `${h}:${m}`;
}

/**
 * Check whether a YYYY-MM-DD + HH:mm slot is in the past (or <= current time today).
 * @param {string} dateYMD
 * @param {string} timeHM
 * @param {Date} [now=new Date()]
 * @returns {boolean}
 */
export function isPastTimeSlot(dateYMD, timeHM, now = new Date()) {
    if (!dateYMD || !timeHM) return false;
    const cleanDate = String(dateYMD).trim().split('T')[0];
    const todayYMD = formatLocalYMD(now);
    if (cleanDate < todayYMD) return true;
    if (cleanDate > todayYMD) return false;

    const match = String(timeHM).trim().match(/^(\d{1,2}):(\d{2})/);
    if (!match) return false;
    const slotMinutes = Number(match[1]) * 60 + Number(match[2]);
    const nowMinutes = now.getHours() * 60 + now.getMinutes();
    return slotMinutes <= nowMinutes;
}

/**
 * Format a YYYY-MM-DD string into short Vietnamese day label (e.g. "Hôm nay, 19/12" or "CN, 20/12").
 * @param {string} dateYMD
 * @returns {string}
 */
export function formatShortDateVI(dateYMD) {
    if (!dateYMD) return '';
    const clean = String(dateYMD).trim().split('T')[0];
    const parts = clean.split('-');
    if (parts.length !== 3) return dateYMD;
    const d = new Date(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2]));
    if (isNaN(d.getTime())) return dateYMD;
    const ddmm = `${String(d.getDate()).padStart(2, '0')}/${String(d.getMonth() + 1).padStart(2, '0')}`;
    if (clean === getTodayYMD()) return `Hôm nay, ${ddmm}`;
    const dayNames = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];
    return `${dayNames[d.getDay()]}, ${ddmm}`;
}

/**
 * Return valid clinic hours and minutes for a custom time selector,
 * hiding any hour/minute that has already passed today.
 * @param {string} dateYMD
 * @param {Date} [now=new Date()]
 * @param {number} [minHour=8]
 * @param {number} [maxHour=20]
 */
export function getSelectableTimeOptions(dateYMD, now = new Date(), minHour = 8, maxHour = 20) {
    const cleanDate = String(dateYMD || '').trim().split('T')[0];
    const todayYMD = formatLocalYMD(now);
    if (!cleanDate || cleanDate < todayYMD) {
        return { hours: [], getMinutesForHour: () => [] };
    }

    const isToday = cleanDate === todayYMD;
    const nowHour = now.getHours();
    const nowMinute = now.getMinutes();

    const getMinutesForHour = (hourStr) => {
        const h = Number(hourStr);
        if (Number.isNaN(h) || h < minHour || h > maxHour) return [];
        if (isToday && h < nowHour) return [];

        const startMin = isToday && h === nowHour ? nowMinute + 1 : 0;
        const endMin = h === maxHour ? 0 : 59;
        const minutes = [];
        for (let m = startMin; m <= endMin; m += 1) {
            minutes.push(String(m).padStart(2, '0'));
        }
        return minutes;
    };

    const hours = [];
    for (let h = minHour; h <= maxHour; h += 1) {
        const hStr = String(h).padStart(2, '0');
        if (getMinutesForHour(hStr).length > 0) {
            hours.push(hStr);
        }
    }

    return { hours, getMinutesForHour };
}
