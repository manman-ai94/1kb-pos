-- 1.0.12 Part A（新增#3）：独立「时段品」规则表 bar_time_window_rule
-- 支持配置可售时间段 + 绑定分类（以后新增到该分类的商品自动按此时段可售） + 批量绑定具体商品
-- 全程幂等可重入；读菜单与下单扣减实时合并求值，零陈旧副本漂移。

CREATE TABLE IF NOT EXISTS bar_time_window_rule (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  name VARCHAR(64) NOT NULL COMMENT '时段规则名称，如早场/晚市/午夜特供',
  windows VARCHAR(512) NOT NULL COMMENT '可售时段JSON数组 [{"start":"20:00","end":"02:00"}]，半开区间[start,end)',
  category_ids VARCHAR(1024) NULL COMMENT '关联商品分类ID列表JSON，以后新增到该分类的商品自动按此时段可售',
  product_ids VARCHAR(4096) NULL COMMENT '批量关联具体商品ID列表JSON',
  enabled BIT(1) NOT NULL DEFAULT b'1' COMMENT '是否启用',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序，越小越靠前',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_tw_rule_tenant (tenant_id, deleted, enabled, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品时段品可售时间段规则表';
