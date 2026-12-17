FROM python:3.13-alpine
WORKDIR /app
COPY traffic.py .
USER 65534:65534
ENTRYPOINT ["python", "-u", "traffic.py"]
