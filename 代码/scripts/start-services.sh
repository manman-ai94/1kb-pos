#!/bin/bash
# 启动数据库（MySQL）和缓存（Redis）。只是这一次启动，不设成开机自启；电脑重启后要再跑一遍。
export PATH="/opt/homebrew/opt/mysql@8.4/bin:/opt/homebrew/bin:$PATH"
brew services run mysql@8.4 >/dev/null 2>&1
brew services run redis >/dev/null 2>&1
mysqladmin -uroot --wait=20 --connect-timeout=3 ping
redis-cli ping
