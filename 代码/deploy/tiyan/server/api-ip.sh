#!/bin/bash
# 打印后端容器在转发网络上的地址（本机的 deploy/tiyan/tunnel.sh 开通道时用）。
sudo docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{if eq $k "creator_store_default"}}{{$v.IPAddress}}{{end}}{{end}}' onekb-pos-api
