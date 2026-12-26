/**
 * 1Kb 品牌常量（与 app/src/utils/brand.ts 保持一致：数字 1、大写 K、小写 b，口号「每一杯，都算数」）
 */
const SLOGAN_PARTS = ['每一杯', '都算数'] as const

export const BRAND = {
  name: '1Kb',
  sloganParts: SLOGAN_PARTS,
  slogan: SLOGAN_PARTS.join('，'),
  platformTitle: '1Kb 平台超管总控台',
  shopTitle: '1Kb 商家经营后台'
} as const
