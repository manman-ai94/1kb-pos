-- 1.1.3 #12：礼品券（商品券）新增单品自选组（groups_json）支持；发券时快照冻结到 bar_member_coupon.groups_json，验券时选商品组 0 元落单
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_coupon_template' AND COLUMN_NAME = 'groups_json');
SET @s := IF(@c = 0, 'ALTER TABLE bar_coupon_template ADD COLUMN groups_json TEXT NULL COMMENT ''商品券单品自选组JSON: [{name,pickQty,items:[{productId,productName,quantity}]}]'' AFTER items_json', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'groups_json');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN groups_json TEXT NULL COMMENT ''发券时冻结的商品券单品自选组快照JSON'' AFTER items_json', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
