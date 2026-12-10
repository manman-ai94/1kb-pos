-- 收尾（2026-12-01）：删掉岗位表里作废的"看全店的数"（can_see_shop）。
-- 整改 B 把它拆成了"看营业数"（can_see_sales）和"看账和提成"（can_see_books），020 已经把老值照搬进 can_see_sales，
-- 代码从那以后不读不写这一栏。删之前在本机库核对过：B 之前建的 1596 个岗位，can_see_sales 跟它全对得上（0 行不一样）。

ALTER TABLE `bar_position` DROP COLUMN `can_see_shop`;
