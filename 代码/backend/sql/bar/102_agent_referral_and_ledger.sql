-- 1.0.0 Batch 3（6A）：代理商单级直推裂变、T+1 可冲红日分润账本与独立打款结算表
-- 全部 4 表已列入 application.yaml yudao.tenant.ignore-tables；bar_agent 与 bar_agent_payout 无 tenant_id 列（同步登记至 tests/global-tables.txt）

CREATE TABLE IF NOT EXISTS bar_agent (
  id bigint NOT NULL AUTO_INCREMENT COMMENT '代理商编号',
  name varchar(64) NOT NULL COMMENT '代理姓名/称呼',
  phone varchar(20) NOT NULL COMMENT '登录手机号（全平台唯一）',
  password_hash varchar(128) NOT NULL COMMENT 'BCrypt 密码哈希',
  invite_code varchar(16) NOT NULL COMMENT '8位脱歧义专属邀请码（不含0/O/1/I/L）',
  rate_bp int NOT NULL DEFAULT 100 COMMENT '默认固定分润万分比（如 100=1.00%，范围 1..500）',
  settle_freeze_days int NOT NULL DEFAULT 15 COMMENT '结算冻结天数（防跨日退款穿仓）',
  carry_balance_fen bigint NOT NULL DEFAULT 0 COMMENT '负分润待冲红滚转余额（分，<=0）',
  status tinyint NOT NULL DEFAULT 1 COMMENT '1 正常 2 停用（停用立即吊销全部代理Token）',
  remark varchar(200) DEFAULT NULL COMMENT '平台备注',
  creator varchar(64) DEFAULT '' COMMENT '创建者',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater varchar(64) DEFAULT '' COMMENT '更新者',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (id),
  UNIQUE KEY uk_phone (phone),
  UNIQUE KEY uk_invite_code (invite_code),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.0.0 代理商独立账号表（物理隔离于 system_users）';

CREATE TABLE IF NOT EXISTS bar_agent_bind (
  id bigint NOT NULL AUTO_INCREMENT COMMENT '绑定记录编号',
  tenant_id bigint NOT NULL COMMENT '被推广门店租户编号（全平台唯一，永久单级直推锁绑）',
  agent_id bigint NOT NULL COMMENT '归属代理商编号',
  invite_code varchar(16) NOT NULL COMMENT '绑定时使用的邀请码快照',
  rate_bp_override int DEFAULT NULL COMMENT '单店特批万分比覆写（空则沿用代理默认 rate_bp）',
  bound_at datetime NOT NULL COMMENT '绑定时间',
  remark varchar(200) DEFAULT NULL COMMENT '备注',
  creator varchar(64) DEFAULT '' COMMENT '创建者',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater varchar(64) DEFAULT '' COMMENT '更新者',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (id),
  UNIQUE KEY uk_tenant_id (tenant_id),
  KEY idx_agent_id (agent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.0.0 代理商与门店单级直推永久归属表';

CREATE TABLE IF NOT EXISTS bar_agent_ledger_daily (
  id bigint NOT NULL AUTO_INCREMENT COMMENT '日账本流水编号',
  agent_id bigint NOT NULL COMMENT '代理商编号',
  tenant_id bigint NOT NULL COMMENT '门店租户编号',
  biz_date date NOT NULL COMMENT '营业日（06:00 切日）',
  channel_gross_fen bigint NOT NULL DEFAULT 0 COMMENT '当日真实通道收款总额（订单+扫码储值，分）',
  channel_refund_fen bigint NOT NULL DEFAULT 0 COMMENT '当日真实通道原路退款总额（分）',
  channel_net_fen bigint NOT NULL DEFAULT 0 COMMENT '当日真实通道净额（可为负，分）',
  rate_bp int NOT NULL COMMENT '当日生效万分比快照',
  commission_fen bigint NOT NULL DEFAULT 0 COMMENT '当日分润（分，有符号整数 floorDiv，退款日可为负自动冲红）',
  status tinyint NOT NULL DEFAULT 0 COMMENT '0 冻结中 1 可结算 2 已并入打款单',
  payout_id bigint DEFAULT NULL COMMENT '关联打款单编号',
  settled_at datetime DEFAULT NULL COMMENT '并入打款单时间',
  creator varchar(64) DEFAULT '' COMMENT '创建者',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater varchar(64) DEFAULT '' COMMENT '更新者',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (id),
  UNIQUE KEY uk_agent_tenant_date (agent_id, tenant_id, biz_date),
  KEY idx_agent_status_date (agent_id, status, biz_date),
  KEY idx_tenant_date (tenant_id, biz_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.0.0 代理商 T+1 可冲红日分润账本';

CREATE TABLE IF NOT EXISTS bar_agent_payout (
  id bigint NOT NULL AUTO_INCREMENT COMMENT '打款结算单编号',
  payout_no varchar(40) NOT NULL COMMENT '打款单号（AP开头）',
  agent_id bigint NOT NULL COMMENT '代理商编号',
  settle_month varchar(7) NOT NULL COMMENT '结算月份 YYYY-MM',
  freeze_cutoff_date date NOT NULL COMMENT '本次结算包含的最晚日账营业日（含）',
  gross_commission_fen bigint NOT NULL DEFAULT 0 COMMENT '本期入账日账分润汇总（含负日冲红，分）',
  carry_in_fen bigint NOT NULL DEFAULT 0 COMMENT '上期负余额结转（<=0，分）',
  payable_fen bigint NOT NULL DEFAULT 0 COMMENT '本期应打款金额（>=0，分）',
  carry_out_fen bigint NOT NULL DEFAULT 0 COMMENT '若净额仍为负，结转下期冲红（<=0，分）',
  status tinyint NOT NULL DEFAULT 0 COMMENT '0 待打款 1 已打款/已结转',
  paid_at datetime DEFAULT NULL COMMENT '实际打款时间',
  bank_voucher varchar(128) DEFAULT NULL COMMENT '打款凭证号/流水号',
  remark varchar(200) DEFAULT NULL COMMENT '备注',
  request_id varchar(64) DEFAULT NULL COMMENT '幂等操作编号',
  creator varchar(64) DEFAULT '' COMMENT '创建者',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater varchar(64) DEFAULT '' COMMENT '更新者',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (id),
  UNIQUE KEY uk_payout_no (payout_no),
  UNIQUE KEY uk_request_id (request_id),
  KEY idx_agent_month (agent_id, settle_month)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.0.0 代理商月度打款与负额结转单';
