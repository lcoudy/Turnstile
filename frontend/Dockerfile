# --- 第 1 阶段：构建环境 (Node) ---
FROM node:20-alpine as builder

WORKDIR /app

# 复制包管理器文件
COPY package.json package-lock.json ./
RUN npm ci

# 复制源代码并构建
COPY . .
RUN npm run build

# --- 第 2 阶段：运行环境 (Nginx) ---
FROM nginx:alpine

# 删除 Nginx 默认配置
RUN rm /etc/nginx/conf.d/default.conf

# 复制自定义 Nginx 配置文件
COPY nginx.conf /etc/nginx/conf.d/

# 将第 1 阶段构建生成的静态文件复制到 Nginx 托管目录
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]