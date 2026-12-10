# -*- coding: utf-8 -*-
"""一次把"美化版"的全部画板按正确顺序生成出来。以后改稿只跑这一个。
顺序不能乱：先生成手机十六张，再盖上工作台和按身份的导航，再生成平板六张、店铺后台九张和平台后台五张，最后统一换文字。
用法：python3 build.py <画板文件夹>
"""
import os
import subprocess
import sys

here = os.path.dirname(os.path.abspath(__file__))
out = sys.argv[1]
for script in ["gen_v2_rest.py", "gen_work.py", "gen_tablet.py", "gen_admin.py", "gen_platform.py", "copy_fix.py"]:
    print("==", script)
    subprocess.run([sys.executable, os.path.join(here, script), out], check=True)
print("全部生成完")
