/**
 * DANH MỤC LÝ DO KHÁM BỆNH & TRIỆU CHỨNG CỦA BỆNH NHÂN
 * Dùng trực tiếp cho cả Patient và Employee khi đặt lịch hẹn.
 */

export const REASON_TABS = [
  { id: 'ALL', label: 'Tất cả' },
  { id: 'DAU_NHUC', label: 'Đau nhức & Cấp cứu' },
  { id: 'SAU_RANG_NUOU', label: 'Sâu răng & Nướu' },
  { id: 'RANG_KHON_CHAN_THUONG', label: 'Răng khôn & Chấn thương' },
  { id: 'DINH_KY_THAM_MY', label: 'Định kỳ & Thẩm mỹ' },
  { id: 'TAI_KHAM', label: 'Tái khám & Theo dõi' },
  { id: 'OTHER', label: 'Khác / Nhập triệu chứng' },
];

export const getReasonCategoryLabel = (category) => {
  switch (category) {
    case 'DAU_NHUC':
      return 'Đau nhức & Cấp cứu';
    case 'SAU_RANG_NUOU':
      return 'Sâu răng & Nướu';
    case 'RANG_KHON_CHAN_THUONG':
      return 'Răng khôn & Chấn thương';
    case 'DINH_KY_THAM_MY':
      return 'Định kỳ & Thẩm mỹ';
    case 'TAI_KHAM':
      return 'Tái khám & Theo dõi';
    default:
      return 'Lý do khác';
  }
};

export const APPOINTMENT_REASONS = [
  // ===== ĐAU NHỨC & CẤP CỨU =====
  {
    id: 'r-dau-01',
    reasonName: 'Đau nhức răng kéo dài',
    category: 'DAU_NHUC',
    description: 'Đau âm ỉ hoặc đau nhói một hoặc nhiều răng, thường tăng lên về đêm hoặc khi ăn nhai.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dau-02',
    reasonName: 'Ê buốt răng khi ăn uống nóng/lạnh',
    category: 'DAU_NHUC',
    description: 'Cảm giác buốt nhói thoáng qua hoặc kéo dài khi dùng đồ nóng, lạnh, chua hoặc ngọt.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dau-03',
    reasonName: 'Sưng đau nướu hoặc một bên má',
    category: 'DAU_NHUC',
    description: 'Vùng nướu hoặc má bị sưng tấy, nóng đỏ, đau khi chạm vào hoặc khi há miệng, nuốt.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dau-04',
    reasonName: 'Áp xe răng, có mủ ở chân răng',
    category: 'DAU_NHUC',
    description: 'Xuất hiện nốt sưng hoặc túi mủ trên nướu kèm đau nhức dữ dội, có thể kèm sốt nhẹ hoặc hôi miệng.',
    estimatedDuration: 45,
  },
  {
    id: 'r-dau-05',
    reasonName: 'Răng lung lay bất thường',
    category: 'DAU_NHUC',
    description: 'Răng vĩnh viễn bị lung lay, lỏng lẻo hoặc có cảm giác thay đổi khớp cắn khi nhai.',
    estimatedDuration: 30,
  },

  // ===== SÂU RĂNG & NƯỚU =====
  {
    id: 'r-sau-01',
    reasonName: 'Phát hiện lỗ sâu, đốm đen trên răng',
    category: 'SAU_RANG_NUOU',
    description: 'Thấy lỗ sâu nhỏ, vết đen/nâu trên mặt nhai hoặc thức ăn thường xuyên bị giắt vào kẽ răng.',
    estimatedDuration: 30,
  },
  {
    id: 'r-sau-02',
    reasonName: 'Chảy máu chân răng khi đánh răng',
    category: 'SAU_RANG_NUOU',
    description: 'Nướu dễ chảy máu khi chải răng, dùng chỉ nha khoa hoặc khi ăn thức ăn cứng.',
    estimatedDuration: 30,
  },
  {
    id: 'r-sau-03',
    reasonName: 'Nướu đỏ, tụt nướu hoặc viêm lợi',
    category: 'SAU_RANG_NUOU',
    description: 'Viền nướu sưng đỏ, nhạy cảm hoặc tụt xuống làm lộ phần chân răng bên dưới.',
    estimatedDuration: 30,
  },
  {
    id: 'r-sau-04',
    reasonName: 'Hơi thở có mùi hôi dai dẳng',
    category: 'SAU_RANG_NUOU',
    description: 'Miệng có mùi khó chịu dù đã vệ sinh hằng ngày, nghi ngờ bệnh lý nướu hoặc sâu răng tiềm ẩn.',
    estimatedDuration: 30,
  },
  {
    id: 'r-sau-05',
    reasonName: 'Nhiều mảng bám, cao răng đóng dày',
    category: 'SAU_RANG_NUOU',
    description: 'Cao răng màu vàng hoặc nâu bám quanh cổ răng gây vướng víu, kém thẩm mỹ và kích ứng nướu.',
    estimatedDuration: 30,
  },

  // ===== RĂNG KHÔN & CHẤN THƯƠNG =====
  {
    id: 'r-khon-01',
    reasonName: 'Đau, sưng vùng răng khôn (răng số 8)',
    category: 'RANG_KHON_CHAN_THUONG',
    description: 'Đau nhức góc hàm trong cùng, lợi trùm sưng đỏ, khó há miệng hoặc khó nuốt.',
    estimatedDuration: 45,
  },
  {
    id: 'r-khon-02',
    reasonName: 'Căng tức vùng răng hàm cuối, nghi răng mọc lệch',
    category: 'RANG_KHON_CHAN_THUONG',
    description: 'Cảm giác chèn ép răng kế cận, đau âm ỉ lan lên thái dương hoặc vùng tai.',
    estimatedDuration: 45,
  },
  {
    id: 'r-khon-03',
    reasonName: 'Răng bị mẻ, nứt hoặc gãy vỡ',
    category: 'RANG_KHON_CHAN_THUONG',
    description: 'Răng bị sứt mẻ, nứt thân răng hoặc vỡ một phần khi ăn đồ cứng hoặc do va chạm.',
    estimatedDuration: 30,
  },
  {
    id: 'r-khon-04',
    reasonName: 'Chấn thương răng miệng do té ngã, tai nạn',
    category: 'RANG_KHON_CHAN_THUONG',
    description: 'Răng bị xô lệch, bật khỏi ổ răng hoặc chảy máu vùng môi, nướu sau va đập.',
    estimatedDuration: 45,
  },
  {
    id: 'r-khon-05',
    reasonName: 'Bong miếng trám hoặc rơi mão răng cũ',
    category: 'RANG_KHON_CHAN_THUONG',
    description: 'Miếng trám trước đây bị vỡ/bung hoặc răng sứ đang gắn bị lỏng, rơi ra ngoài.',
    estimatedDuration: 30,
  },

  // ===== ĐỊNH KỲ & THẨM MỸ =====
  {
    id: 'r-dk-01',
    reasonName: 'Khám răng định kỳ kiểm tra tổng quát',
    category: 'DINH_KY_THAM_MY',
    description: 'Kiểm tra sức khỏe răng miệng định kỳ 6 tháng/lần để tầm soát sớm sâu răng và viêm nha chu.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dk-02',
    reasonName: 'Răng ố vàng, xỉn màu muốn tư vấn',
    category: 'DINH_KY_THAM_MY',
    description: 'Răng bị sẫm màu do thực phẩm, trà/cà phê hoặc bẩm sinh, muốn kiểm tra và tư vấn cải thiện.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dk-03',
    reasonName: 'Răng thưa, hô, móm hoặc mọc lệch lạc',
    category: 'DINH_KY_THAM_MY',
    description: 'Răng chen chúc, sai khớp cắn hoặc kẽ răng thưa, cần bác sĩ thăm khám và tư vấn hướng xử lý.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dk-04',
    reasonName: 'Mất răng ảnh hưởng ăn nhai hoặc thẩm mỹ',
    category: 'DINH_KY_THAM_MY',
    description: 'Thiếu một hoặc nhiều răng gây khó nhai, xô lệch răng kế cận, cần đánh giá tình trạng xương hàm.',
    estimatedDuration: 30,
  },
  {
    id: 'r-dk-05',
    reasonName: 'Khám răng cho trẻ em (sâu sữa / thay răng)',
    category: 'DINH_KY_THAM_MY',
    description: 'Trẻ đau răng sữa, răng sữa lung lay đến tuổi thay hoặc cần theo dõi quá trình mọc răng vĩnh viễn.',
    estimatedDuration: 30,
  },

  // ===== TÁI KHÁM & THEO DÕI =====
  {
    id: 'r-tk-01',
    reasonName: 'Tái khám sau điều trị (trám, tủy, nhổ răng)',
    category: 'TAI_KHAM',
    description: 'Kiểm tra mức độ hồi phục, cắt chỉ hoặc theo dõi diễn tiến triệu chứng sau buổi điều trị trước.',
    estimatedDuration: 30,
  },
  {
    id: 'r-tk-02',
    reasonName: 'Tái khám chỉnh nha định kỳ',
    category: 'TAI_KHAM',
    description: 'Đến lịch theo dõi tiến độ, kiểm tra lực kéo hoặc trao đổi tình trạng trong quá trình niềng răng.',
    estimatedDuration: 30,
  },
  {
    id: 'r-tk-03',
    reasonName: 'Bung mắc cài, tuột dây cung hoặc cấn má',
    category: 'TAI_KHAM',
    description: 'Khí cụ niềng răng bị lỏng, đâm vào môi/má gây trầy xước hoặc khó chịu khi nói chuyện, ăn nhai.',
    estimatedDuration: 30,
  },
  {
    id: 'r-tk-04',
    reasonName: 'Khó chịu, cộm cấn vùng răng phục hình cũ',
    category: 'TAI_KHAM',
    description: 'Cảm giác cấn khớp cắn, ê nhức hoặc hay giắt thức ăn quanh vùng răng đã làm trước đó.',
    estimatedDuration: 30,
  },
];

const REASON_SPECIALTY_RECOMMENDATIONS = {
  'r-dau-01': ['Nha khoa tổng quát'],
  'r-dau-02': ['Nha khoa tổng quát'],
  'r-dau-03': ['Nha khoa tổng quát', 'Nha chu'],
  'r-dau-04': ['Nha khoa tổng quát'],
  'r-dau-05': ['Nha khoa tổng quát'],
  'r-sau-01': ['Nha khoa tổng quát'],
  'r-sau-02': ['Nha chu'],
  'r-sau-03': ['Nha chu'],
  'r-sau-04': ['Nha chu', 'Nha khoa tổng quát'],
  'r-sau-05': ['Nha chu'],
  'r-khon-01': ['Nhổ răng', 'Nha khoa tổng quát'],
  'r-khon-02': ['Nhổ răng', 'Nha khoa tổng quát'],
  'r-khon-03': ['Nha khoa tổng quát'],
  'r-khon-04': ['Nha khoa tổng quát'],
  'r-khon-05': ['Thẩm mỹ nha khoa', 'Nha khoa tổng quát'],
  'r-dk-01': ['Nha khoa tổng quát'],
  'r-dk-02': ['Thẩm mỹ nha khoa'],
  'r-dk-03': ['Chỉnh nha'],
  'r-dk-04': ['Implant'],
  'r-dk-05': ['Nha khoa tổng quát'],
  'r-tk-01': ['Nha khoa tổng quát'],
  'r-tk-02': ['Chỉnh nha'],
  'r-tk-03': ['Chỉnh nha'],
  'r-tk-04': ['Thẩm mỹ nha khoa', 'Nha khoa tổng quát'],
};

const SPECIALTY_MATCH_TERMS = {
  Implant: ['implant'],
  'Thẩm mỹ nha khoa': ['thẩm mỹ', 'răng sứ'],
  'Chỉnh nha': ['chỉnh nha', 'niềng'],
  'Nha chu': ['nha chu', 'periodont'],
  'Nhổ răng': ['nhổ răng', 'răng khôn'],
  'Nha khoa tổng quát': ['tổng quát', 'nha khoa tổng quát'],
};

const CATEGORY_SPECIALTY_RECOMMENDATIONS = {
  DAU_NHUC: ['Nha khoa tổng quát'],
  SAU_RANG_NUOU: ['Nha khoa tổng quát', 'Nha chu'],
  RANG_KHON_CHAN_THUONG: ['Nhổ răng', 'Nha khoa tổng quát'],
  DINH_KY_THAM_MY: ['Nha khoa tổng quát'],
  TAI_KHAM: ['Nha khoa tổng quát'],
};

export const getRecommendedSpecialties = (reason) => {
  if (!reason) return [];

  const reasonId = reason.id || reason.serviceCode;
  if (reasonId && REASON_SPECIALTY_RECOMMENDATIONS[reasonId]) {
    return REASON_SPECIALTY_RECOMMENDATIONS[reasonId];
  }

  const reasonText = `${reason.serviceName || reason.reasonName || ''} ${reason.description || ''}`.toLowerCase();
  if (/niềng|chỉnh nha|mắc cài|dây cung/.test(reasonText)) return ['Chỉnh nha'];
  if (/implant|mất răng|cấy ghép/.test(reasonText)) return ['Implant'];
  if (/răng sứ|thẩm mỹ|ố vàng|xỉn màu/.test(reasonText)) return ['Thẩm mỹ nha khoa'];
  if (/trám răng|miếng trám|hàn răng/.test(reasonText)) return ['Nha khoa tổng quát'];
  if (/răng khôn|đau răng|nhổ răng/.test(reasonText)) return ['Nhổ răng', 'Nha khoa tổng quát'];
  if (/nướu|nha chu|cao răng|chảy máu chân răng/.test(reasonText)) return ['Nha chu'];

  return CATEGORY_SPECIALTY_RECOMMENDATIONS[reason.category] || [];
};

export const isDentistRecommendedForReason = (dentist, reason) => {
  const specialties = getRecommendedSpecialties(reason);
  const dentistSpecialties = [
    ...(Array.isArray(dentist?.specialtyLabels) ? dentist.specialtyLabels : []),
    dentist?.specialization,
  ]
    .filter(Boolean)
    .join(' ')
    .toLowerCase();

  return specialties.some((specialty) =>
    (SPECIALTY_MATCH_TERMS[specialty] || [specialty.toLowerCase()])
      .some((term) => dentistSpecialties.includes(term))
  );
};
