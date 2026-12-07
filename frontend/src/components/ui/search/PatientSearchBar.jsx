import { useState, useRef, useEffect, useCallback } from 'react';
import { createPortal } from 'react-dom';
import { Phone, Search, RefreshCw, X, RotateCcw, ChevronDown, Check } from 'lucide-react';
import { getPatients } from '../../../services/patient.service';
import Loading from '../Loading';

const formatPatientOptionLabel = (p) => {
  if (!p) return '';
  const phoneStr = p.phone || p.phoneNumber || p.user?.phone || 'Chưa có SĐT';
  const codeStr = p.patientCode ? ` (${p.patientCode})` : '';
  const nameStr = p.fullName || p.patientName || p.name || p.user?.fullName || 'Bệnh nhân';
  return `${phoneStr} — ${nameStr}${codeStr}`;
};

/**
 * PatientSearchBar - Component tìm kiếm và chọn nhanh bệnh nhân dùng chung
 * Chỉ gọi API tải danh sách bệnh nhân khi người dùng bấm mở selectbox (kèm trạng thái Loading).
 */
export default function PatientSearchBar({
  patientOptions = [],
  loadingPatientOptions = false,
  onLoadPatientOptions = null,
  selectedPatient = null,
  selectedPatientId = null,
  onSelectPatient,
  onClearPatient,
  phoneSearchQuery = '',
  setPhoneSearchQuery,
  onSearchPhone,
  searchingPhone = false,
  hasPatient = false,
  className = '',
  selectLabel = 'Chọn nhanh bệnh nhân:',
  inputLabel = 'Hoặc nhập SĐT cần tìm:',
  selectPlaceholder = '-- Chọn bệnh nhân từ danh sách (SĐT — Họ tên) --',
  inputPlaceholder = 'Nhập SĐT...',
  showBorder = true,
  hideLabels = false,
}) {
  const [isOpen, setIsOpen] = useState(false);
  const [internalOptions, setInternalOptions] = useState([]);
  const [internalLoading, setInternalLoading] = useState(false);
  const [dropdownStyle, setDropdownStyle] = useState(null);

  const triggerRef = useRef(null);
  const dropdownRef = useRef(null);
  const hasLoadedRef = useRef(false);
  const inFlightRef = useRef(false);

  const effectiveOptions = patientOptions.length > 0 ? patientOptions : internalOptions;
  const isLoadingOptions = Boolean(loadingPatientOptions || internalLoading);

  const currentVal =
    selectedPatientId ||
    selectedPatient?.id ||
    selectedPatient?.patientCode ||
    '';

  const isPatientActive = Boolean(hasPatient || selectedPatient || selectedPatientId);

  const matchedOption = currentVal
    ? effectiveOptions.find(
        (p) =>
          String(p.id) === String(currentVal) ||
          String(p.patientCode) === String(currentVal)
      )
    : null;

  const displaySelectedLabel = matchedOption
    ? formatPatientOptionLabel(matchedOption)
    : selectedPatient && (selectedPatient.fullName || selectedPatient.patientName || selectedPatient.patientCode)
      ? formatPatientOptionLabel(selectedPatient)
      : '';

  const updateDropdownPosition = useCallback(() => {
    if (!triggerRef.current) return;
    const rect = triggerRef.current.getBoundingClientRect();
    const viewportHeight = window.innerHeight;
    const viewportWidth = window.innerWidth;
    const spaceBelow = viewportHeight - rect.bottom - 12;
    const spaceAbove = rect.top - 12;
    const preferredHeight = 320;
    const openUpward = spaceBelow < 200 && spaceAbove > spaceBelow;
    const maxHeight = Math.max(160, Math.min(preferredHeight, openUpward ? spaceAbove : spaceBelow));
    const width = Math.min(Math.max(rect.width, 320), viewportWidth - 16);
    const left = Math.min(Math.max(8, rect.left), viewportWidth - width - 8);

    setDropdownStyle({
      position: 'fixed',
      left,
      width,
      ...(openUpward
        ? { bottom: viewportHeight - rect.top + 4 }
        : { top: rect.bottom + 4 }),
      maxHeight,
      zIndex: 9999,
    });
  }, []);

  const fetchOptionsOnDemand = useCallback(async () => {
    if (inFlightRef.current) return;
    inFlightRef.current = true;
    setInternalLoading(true);
    try {
      if (onLoadPatientOptions) {
        const res = await onLoadPatientOptions();
        if (Array.isArray(res)) {
          setInternalOptions(res);
        }
      } else {
        const res = await getPatients();
        const raw = Array.isArray(res) ? res : res?.data || res?.result || [];
        setInternalOptions(Array.isArray(raw) ? raw : []);
      }
      hasLoadedRef.current = true;
    } catch (err) {
      console.warn('Lỗi tải danh sách bệnh nhân:', err);
    } finally {
      inFlightRef.current = false;
      setInternalLoading(false);
    }
  }, [onLoadPatientOptions]);

  const handleToggleDropdown = () => {
    if (isOpen) {
      setIsOpen(false);
      return;
    }
    updateDropdownPosition();
    setIsOpen(true);
    if (!hasLoadedRef.current && effectiveOptions.length === 0 && !isLoadingOptions) {
      fetchOptionsOnDemand();
    }
  };

  useEffect(() => {
    if (!isOpen) return;

    updateDropdownPosition();

    const handleClickOutside = (e) => {
      if (
        triggerRef.current &&
        !triggerRef.current.contains(e.target) &&
        dropdownRef.current &&
        !dropdownRef.current.contains(e.target)
      ) {
        setIsOpen(false);
      }
    };

    const handleKeyDown = (e) => {
      if (e.key === 'Escape') {
        setIsOpen(false);
      }
    };

    const handleReposition = (e) => {
      if (dropdownRef.current && dropdownRef.current.contains(e.target)) {
        return;
      }
      updateDropdownPosition();
    };

    document.addEventListener('mousedown', handleClickOutside);
    document.addEventListener('keydown', handleKeyDown);
    window.addEventListener('resize', handleReposition);
    window.addEventListener('scroll', handleReposition, true);

    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      document.removeEventListener('keydown', handleKeyDown);
      window.removeEventListener('resize', handleReposition);
      window.removeEventListener('scroll', handleReposition, true);
    };
  }, [isOpen, updateDropdownPosition]);

  const handleSelectOption = (patientItem) => {
    setIsOpen(false);
    if (!patientItem) {
      if (onClearPatient) onClearPatient();
      return;
    }
    if (onSelectPatient) {
      onSelectPatient(patientItem);
    }
  };

  const handleFormSubmit = (e) => {
    e.preventDefault();
    if (onSearchPhone) {
      onSearchPhone(e);
    }
  };

  const basePaddingClass = className.includes('p-0') ? '' : 'px-4 py-2.5';
  const baseBgClass = className.includes('bg-') ? '' : 'bg-slate-50/90';
  const borderClass = showBorder && isPatientActive ? 'border-b border-slate-200/80' : '';

  return (
    <div className={`${basePaddingClass} ${baseBgClass} ${borderClass} ${className}`}>
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3">
        {/* Selectbox chọn nhanh bệnh nhân (chỉ gọi API khi bấm mở) */}
        <div className="w-full sm:w-[320px] md:w-[380px] shrink-0">
          {!hideLabels && selectLabel && (
            <label className="block text-[11px] font-bold text-slate-700 mb-1 flex items-center gap-1">
              <Phone size={12} className="text-teal-700" />
              <span>{selectLabel}</span>
              {isLoadingOptions && (
                <RefreshCw size={11} className="animate-spin text-teal-700 ml-1" />
              )}
            </label>
          )}

          <button
            ref={triggerRef}
            type="button"
            onClick={handleToggleDropdown}
            aria-haspopup="listbox"
            aria-expanded={isOpen}
            className={`w-full flex items-center justify-between gap-2 rounded-sm border bg-white px-3 py-1.5 text-left text-xs font-semibold shadow-2xs transition-all cursor-pointer h-[32px] ${
              isOpen
                ? 'border-teal-600 ring-1 ring-teal-500 text-slate-900'
                : 'border-slate-300 text-slate-800 hover:border-slate-400'
            }`}
          >
            <span className={`truncate ${displaySelectedLabel ? 'text-slate-800' : 'text-slate-500'}`}>
              {displaySelectedLabel || selectPlaceholder}
            </span>
            {isLoadingOptions ? (
              <RefreshCw size={13} className="animate-spin text-teal-700 shrink-0" />
            ) : (
              <ChevronDown
                size={14}
                className={`text-slate-500 shrink-0 transition-transform duration-150 ${
                  isOpen ? 'rotate-180 text-teal-700' : ''
                }`}
              />
            )}
          </button>

          {isOpen &&
            dropdownStyle &&
            createPortal(
              <div
                ref={dropdownRef}
                role="listbox"
                style={dropdownStyle}
                className="flex flex-col rounded-lg border border-slate-200 bg-white shadow-xl overflow-hidden"
              >
                {isLoadingOptions ? (
                  <div className="py-2">
                    <Loading
                      size="sm"
                      title="Đang tải danh sách bệnh nhân..."
                      subtitle="Vui lòng đợi trong giây lát"
                    />
                  </div>
                ) : (
                  <>
                    <div className="flex items-center justify-between px-3 py-1.5 bg-slate-50 border-b border-slate-100 text-[11px] shrink-0">
                      <span className="font-semibold text-slate-500">
                        Danh sách bệnh nhân ({effectiveOptions.length})
                      </span>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          fetchOptionsOnDemand();
                        }}
                        className="inline-flex items-center gap-1 text-teal-700 hover:text-teal-900 font-semibold cursor-pointer"
                        title="Làm mới danh sách bệnh nhân"
                      >
                        <RefreshCw size={11} />
                        <span>Làm mới</span>
                      </button>
                    </div>

                    <div className="overflow-y-auto py-1 flex-1">
                      <button
                        type="button"
                        role="option"
                        aria-selected={!currentVal}
                        onClick={() => handleSelectOption(null)}
                        className={`w-full flex items-center justify-between gap-2 px-3 py-2 text-left text-xs transition-colors cursor-pointer ${
                          !currentVal
                            ? 'bg-teal-50/70 text-teal-800 font-semibold'
                            : 'text-slate-500 hover:bg-slate-50'
                        }`}
                      >
                        <span className="truncate">{selectPlaceholder}</span>
                        {!currentVal && <Check size={13} className="text-teal-700 shrink-0" />}
                      </button>

                      {effectiveOptions.length === 0 ? (
                        <div className="px-3 py-6 text-center text-xs text-slate-400">
                          Chưa có dữ liệu bệnh nhân.
                        </div>
                      ) : (
                        effectiveOptions.map((p) => {
                          const keyVal = p.id || p.patientCode;
                          const isSelected =
                            Boolean(currentVal) &&
                            (String(p.id) === String(currentVal) ||
                              String(p.patientCode) === String(currentVal));
                          const label = formatPatientOptionLabel(p);

                          return (
                            <button
                              key={keyVal}
                              type="button"
                              role="option"
                              aria-selected={isSelected}
                              onClick={() => handleSelectOption(p)}
                              className={`w-full flex items-center justify-between gap-2 px-3 py-2 text-left text-xs transition-colors cursor-pointer ${
                                isSelected
                                  ? 'bg-teal-50 text-teal-900 font-bold'
                                  : 'text-slate-700 font-medium hover:bg-slate-50 hover:text-slate-900'
                              }`}
                            >
                              <span className="truncate" title={label}>
                                {label}
                              </span>
                              {isSelected && <Check size={13} className="text-teal-700 shrink-0" />}
                            </button>
                          );
                        })
                      )}
                    </div>
                  </>
                )}
              </div>,
              document.body
            )}
        </div>

        {/* Ô nhập SĐT tìm kiếm trực tiếp */}
        <form onSubmit={handleFormSubmit} className="flex items-end gap-2 shrink-0">
          <div>
            {!hideLabels && inputLabel && (
              <label className="block text-[11px] font-bold text-slate-700 mb-1">
                {inputLabel}
              </label>
            )}
            <div className="relative">
              <input
                type="text"
                value={phoneSearchQuery}
                onChange={(e) => setPhoneSearchQuery && setPhoneSearchQuery(e.target.value)}
                placeholder={inputPlaceholder}
                className="w-40 sm:w-48 rounded-sm border border-slate-300 bg-white pl-8 pr-7 py-1.5 text-xs font-medium text-slate-900 placeholder:text-slate-400 focus:border-teal-600 focus:ring-1 focus:ring-teal-500 shadow-2xs"
              />
              <Phone size={13} className="absolute left-2.5 top-1/2 -translate-y-1/2 text-teal-700" />
              {phoneSearchQuery && (
                <button
                  type="button"
                  onClick={() => setPhoneSearchQuery && setPhoneSearchQuery('')}
                  className="absolute right-2 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-600 cursor-pointer"
                >
                  <X size={12} />
                </button>
              )}
            </div>
          </div>

          <button
            type="submit"
            disabled={searchingPhone}
            className="flex items-center gap-1.5 rounded-sm bg-teal-700 hover:bg-teal-800 px-3.5 py-1.5 text-xs font-bold text-white shadow-2xs disabled:opacity-50 transition-colors cursor-pointer whitespace-nowrap h-[32px]"
          >
            {searchingPhone ? (
              <RefreshCw size={13} className="animate-spin" />
            ) : (
              <Search size={13} />
            )}
            <span>{searchingPhone ? 'Đang tìm...' : 'Tìm kiếm'}</span>
          </button>

          {isPatientActive && onClearPatient && (
            <button
              type="button"
              onClick={onClearPatient}
              className="flex items-center gap-1 rounded-sm border border-slate-300 bg-white hover:bg-slate-50 px-2.5 py-1.5 text-xs font-bold text-slate-700 shadow-2xs transition-colors cursor-pointer h-[32px]"
              title="Đóng hồ sơ bệnh nhân hiện tại để tìm bệnh nhân khác"
            >
              <RotateCcw size={12} />
              <span>Đổi BN</span>
            </button>
          )}
        </form>
      </div>
    </div>
  );
}
