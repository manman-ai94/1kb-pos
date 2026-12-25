-- 1.0.12-rc2 P2-2：将 bar_time_window_rule 的 category_ids 与 product_ids 升级为 TEXT NULL，
-- 防止长商品 ID 满绑 500 款时触发 VARCHAR(4096) 超长报错（完全幂等，兼容已执行过 120 的既有库）。

ALTER TABLE `bar_time_window_rule`
    MODIFY COLUMN `category_ids` TEXT NULL COMMENT '关联商品分类ID列表JSON，以后新增到该分类的商品自动按此时段可售',
    MODIFY COLUMN `product_ids`  TEXT NULL COMMENT '批量关联具体商品ID列表JSON';
