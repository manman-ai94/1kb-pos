-- 整改 D：预设优惠能用的酒。
-- 打折、满减都能限定范围：分类（kind 1）加上某一款酒（kind 2），带保存时的名字，酒单上删了也认得出。空着就是整单。
-- 送酒不用这一栏（送哪款酒还是 gift_product_id）。
-- category_ids 不删：整改 D 的代码写完以后不再读写，留着对照、回退；老数据在 bar-later/045 里搬进 scope。
-- "新建时可以先停用"用原来的 enabled，不改表。

ALTER TABLE `bar_promo`
  ADD COLUMN `scope` json NULL COMMENT '能用这条优惠的酒：[{"kind":1,"id":3,"name":"招牌"},{"kind":2,"id":17,"name":"金汤力"}]。kind 1 是分类、2 是某一款酒，name 是保存时的名字（酒单上删了也认得出）。空着就是整单。打折、满减都能用；送酒不用' AFTER `category_ids`,
  MODIFY COLUMN `category_ids` json NULL COMMENT '（整改 D 起不再读写，换成 scope；留着对照、回退）打折只对哪几个分类的酒算';
