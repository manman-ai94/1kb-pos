#!/bin/bash
# 停掉数据库和缓存。
export PATH="/opt/homebrew/bin:$PATH"
brew services stop mysql@8.4
brew services stop redis
