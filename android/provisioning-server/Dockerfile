FROM nginx:1.27-alpine

RUN apk add --no-cache python3 libqrencode-tools

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY entrypoint.py /usr/local/bin/entrypoint.py
RUN chmod +x /usr/local/bin/entrypoint.py

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1

ENTRYPOINT ["/usr/local/bin/entrypoint.py"]
