// @ts-nocheck
// 6.3 老板看板的演示数据：从母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html 的 state）原样取出来的，一个数都没改。
// 这个文件不引任何别的文件（core.ts 要引它，不能绕回去）。真数据下这些字段由 live.ts 从后端填，形状见 6.3-看板数据约定.md。
export function board63Demo() {
  return {
    bossRange: 'today',
    bossBaselineKey: 'lastWeekDay',
    dashboardData: {
      today: {
        label: '今日',
        rev: 5662, gift: 156, giftCnt: 2, disc: 302, cardTopup: 2000, cardSpend: 420, orders: 14, fixedDaily: 1170,
        wxRev: 3120, aliRev: 1180, cashRev: 862, groupRev: 500,
        points: [
          { t: '20:00', rev: 520, orders: 2 },
          { t: '21:00', rev: 1380, orders: 4 },
          { t: '22:00', rev: 3420, orders: 9 },
          { t: '23:00', rev: 4860, orders: 12 },
          { t: '现在', rev: 5662, orders: 14 }
        ],
        recent7: [3400, 3850, 4100, 3920, 4680, 5120, 5662],
        streakText: '近 7 晚趋势：连续 3 晚走高',
        baselines: {
          yesterday: { short: '昨日', tag: '昨日此时', points: [760, 2240, 4120, 5480, 6280] },
          lastWeekDay: { short: '上周四', tag: '上周四此时', points: [480, 1460, 2410, 3720, 4480] }
        },
        team: [
          { name: '阿杰', short: '杰', amt: 2860, orders: 7 },
          { name: '林夕', short: '夕', amt: 1780, orders: 4 },
          { name: '小陈', short: '陈', amt: 1022, orders: 3 }
        ]
      },
      yesterday: {
        label: '昨日',
        rev: 6280, gift: 320, giftCnt: 3, disc: 160, cardTopup: 1500, cardSpend: 520, orders: 16, fixedDaily: 1170,
        wxRev: 3420, aliRev: 1380, cashRev: 940, groupRev: 540,
        points: [
          { t: '20:00', rev: 760, orders: 2 },
          { t: '21:00', rev: 2240, orders: 6 },
          { t: '22:00', rev: 4120, orders: 10 },
          { t: '23:00', rev: 5480, orders: 14 },
          { t: '打烊', rev: 6280, orders: 16 }
        ],
        recent7: [3150, 3400, 3850, 4100, 3920, 5120, 6280],
        streakText: '昨日全晚收官 · 较上周三 +10%',
        baselines: {
          default: { short: '上周三', tag: '上周三全晚', points: [620, 1780, 3260, 4720, 5690] }
        },
        team: [
          { name: '林夕', short: '夕', amt: 2940, orders: 7 },
          { name: '阿杰', short: '杰', amt: 2180, orders: 6 },
          { name: '小陈', short: '陈', amt: 1160, orders: 3 }
        ]
      },
      week: {
        label: '本周',
        rev: 31840, gift: 890, giftCnt: 11, disc: 1620, cardTopup: 8500, cardSpend: 2860, orders: 82, fixedDaily: 8190,
        wxRev: 18420, aliRev: 6890, cashRev: 3630, groupRev: 2900,
        points: [
          { t: '周一', rev: 3200, orders: 9 },
          { t: '周三', rev: 4650, orders: 12 },
          { t: '周五', rev: 8120, orders: 20 },
          { t: '周六', rev: 10208, orders: 27 },
          { t: '今日', rev: 5662, orders: 14 }
        ],
        recent7: [25100, 27400, 28900, 29600, 31840],
        streakText: '近 5 周势头：稳步攀升',
        baselines: {
          default: { short: '上周同期', tag: '上周同期', points: [2800, 4900, 6600, 8950, 4480] }
        },
        team: [
          { name: '阿杰', short: '杰', amt: 16420, orders: 43 },
          { name: '林夕', short: '夕', amt: 11940, orders: 30 },
          { name: '小陈', short: '陈', amt: 3480, orders: 9 }
        ]
      },
      month: {
        label: '本月',
        rev: 118420, gift: 3420, giftCnt: 42, disc: 6840, cardTopup: 26000, cardSpend: 11400, orders: 306, fixedDaily: 35100,
        wxRev: 69200, aliRev: 25140, cashRev: 13280, groupRev: 10800,
        points: [
          { t: 'W1', rev: 26400, orders: 69 },
          { t: 'W2', rev: 29800, orders: 77 },
          { t: 'W3', rev: 30380, orders: 78 },
          { t: 'W4', rev: 31840, orders: 82 }
        ],
        recent7: [96000, 104200, 112500, 118420],
        streakText: '近 4 月势头：月度新高',
        baselines: {
          default: { short: '上月同期', tag: '上月同期', points: [24200, 27100, 29400, 28600] }
        },
        team: [
          { name: '阿杰', short: '杰', amt: 58900, orders: 152 },
          { name: '林夕', short: '夕', amt: 43120, orders: 112 },
          { name: '小陈', short: '陈', amt: 16400, orders: 42 }
        ]
      }
    },
    smsAutoFallback: true,
    lockerWakeTone: 'casual',
    lockerWakeTab: 'urgent',
    lockerWakeGuestTail: null,
    lockerRemindedGuests: {},
    // 存酒到期唤醒用的名单：就是母本的 state.lockers（母本的唤醒直接读酒柜）。这里单放一份叫 wakeLockers，
    // 不动 6.2 酒柜页、客人端在用的 state.lockers（那两页今晚不改）；真数据下由后端的唤醒名单接口填
    wakeLockers: [
      { slot: 'A01', occupied: true, inUseTable: null, guest: '林先生', phone: '13800138842', tail: '8842', wine: '麦卡伦 12 年双桶', remain: 6, expireDays: 42, code: '1KB-8842', pref: '偏爱少糖老冰', staff: '阿杰', lastSpend: 2480 },
      { slot: 'A03', occupied: true, inUseTable: null, guest: '林先生', phone: '13800138842', tail: '8842', wine: '山崎 12 年单一麦芽', remain: 4, expireDays: 28, code: '1KB-8843', pref: '大冰球纯饮', staff: '阿杰', lastSpend: 2480 },
      { slot: 'A02', occupied: true, inUseTable: null, guest: '周女士', phone: '13911225910', tail: '5910', wine: '响 和风醇韵', remain: 3, expireDays: 1, code: '1KB-5910', pref: '加苏打水', staff: '阿杰', lastSpend: 1280 },
      { slot: 'A04', occupied: true, inUseTable: null, guest: '周女士', phone: '13911225910', tail: '5910', wine: '白州 12 年', remain: 5, expireDays: 2, code: '1KB-5911', pref: '加苏打水', staff: '阿杰', lastSpend: 1280 },
      { slot: 'B01', occupied: true, inUseTable: null, guest: '陆先生', phone: '13688993301', tail: '3301', wine: '拉弗格 10 年', remain: 5, expireDays: 2, code: '1KB-3301', pref: '纯饮老冰', staff: '林夕', lastSpend: 2150 },
      { slot: 'B03', occupied: true, inUseTable: null, guest: '唐小姐', phone: '13822107745', tail: '7745', wine: '植物学家金酒', remain: 4, expireDays: 2, code: '1KB-7745', pref: '配西柚汤力', staff: '阿杰', lastSpend: 1620 },
      { slot: 'B04', occupied: true, inUseTable: null, guest: '何先生', phone: '13799018832', tail: '8832', wine: '格兰威特 15 年', remain: 6, expireDays: 3, code: '1KB-8832', pref: '大厅卡座', staff: '小陈', lastSpend: 2890 },
      { slot: 'C01', occupied: true, inUseTable: null, guest: '顾小姐', phone: '13755662019', tail: '2019', wine: '亨利爵士金酒', remain: 6, expireDays: 5, code: '1KB-2019', pref: '配青瓜汤力', staff: '阿杰', lastSpend: 960 },
      { slot: 'C02', occupied: true, inUseTable: null, guest: '沈总', phone: '13588116608', tail: '6608', wine: '格兰菲迪 15 年', remain: 4, expireDays: 6, code: '1KB-6608', pref: '包厢常客', staff: '小陈', lastSpend: 3600 },
      { slot: 'B02', occupied: true, inUseTable: null, guest: '许先生', phone: '13966004412', tail: '4412', wine: '尊尼获加蓝牌', remain: 4, expireDays: -2, code: '1KB-4412', pref: '纯饮配矿泉水', staff: '林夕', lastSpend: 1480 },
      { slot: 'C03', occupied: true, inUseTable: null, guest: '方女士', phone: '13811093327', tail: '3327', wine: '麦卡伦 15 年', remain: 5, expireDays: -5, code: '1KB-3327', pref: '老冰球慢饮', staff: '阿杰', lastSpend: 3260 }
    ]
  }
}
