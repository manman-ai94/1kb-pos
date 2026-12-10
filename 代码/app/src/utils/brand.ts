/**
 * 产品的名字和口号。要换口号只改这里。
 * 后台网页那边还有一份一样的：admin-web/src/views/shop/brand.ts，两处要一起改。
 * 口号拆成几段：单独摆出来的时候不带标点，段和段之间空一小格；写进句子里的时候用逗号连起来。
 */
const SLOGAN_PARTS = ['每一杯', '都算数']

export const BRAND = {
  name: '1Kb',
  sloganParts: SLOGAN_PARTS,
  slogan: SLOGAN_PARTS.join('，')
}
