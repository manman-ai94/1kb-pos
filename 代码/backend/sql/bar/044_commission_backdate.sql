-- 整改 D：第一次设提成规则时，可以选"本月已结的单也算"。
-- 只在这家店从没存过规则、而且本月已经有结清的单时能选；选了，这一版的生效时间是本月营业日 1 号起最早开的那一班的开班时间。
-- 规则按每张单第一次结清的那一刻（结清记录的 rule_at）挑，所以本月前面结的单一下子都有了提成，上个月的不受影响。

ALTER TABLE `bar_commission_rule`
  ADD COLUMN `backdated` bit(1) NOT NULL DEFAULT b'0' COMMENT '这一版是第一次设规则时选了"本月已结的单也算"的（生效时间提前到本月第一班的开班时间）' AFTER `effective_from`;
