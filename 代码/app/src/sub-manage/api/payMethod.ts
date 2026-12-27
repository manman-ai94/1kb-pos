// 1.3.0 Slice 3：独立支付方式管理 API（sub-manage 分包，0 占主包）
export {
  getPayMethods,
  createPayMethod,
  updatePayMethod,
  togglePayMethod,
  deletePayMethod,
  type PayMethodItem,
  type PayMethodSaveBody,
} from '@/api/bar/pay'
