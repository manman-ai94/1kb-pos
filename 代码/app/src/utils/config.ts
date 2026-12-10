// 后端的地址。开发时读 .env.development；上线时在打包配置里换成正式地址。
export const API_BASE: string = (import.meta.env.VITE_API_BASE as string) || 'http://127.0.0.1:48080/admin-api'
