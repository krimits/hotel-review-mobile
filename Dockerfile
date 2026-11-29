FROM nginx:stable-alpine

# Cloud Run injects PORT (default 8080); restrict envsubst strictly to PORT
ENV PORT=8080
ENV NGINX_ENVSUBST_FILTER="^PORT$"

RUN rm -rf /usr/share/nginx/html/* /etc/nginx/conf.d/default.conf

COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY index.html /usr/share/nginx/html/index.html

EXPOSE 8080

CMD ["nginx", "-g", "daemon off;"]
