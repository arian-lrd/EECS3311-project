FROM mcr.microsoft.com/playwright/java:v1.64.0-noble
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends python3-venv socat \
    && rm -rf /var/lib/apt/lists/*
RUN ln -s "$(find /ms-playwright -type f -name chrome -print -quit)" /usr/local/bin/huntassist-chromium
ENV HUNTASSIST_BROWSER=/usr/local/bin/huntassist-chromium
RUN python3 -m venv /opt/runner
ENV PATH="/opt/runner/bin:${PATH}"
WORKDIR /lesson
RUN python -m pip install --no-cache-dir "kuma-defuzex[otlp]==0.3.10"
COPY evaluate.py preflight.py java_session.py local_model.py entrypoint.sh ./
COPY requirement.md my-agent.jar /workspace/
ENV OTEL_TRACES_EXPORTER=otlp OTEL_METRICS_EXPORTER=none OTEL_LOGS_EXPORTER=none
ENV PYTHONUNBUFFERED=1
ENTRYPOINT ["./entrypoint.sh"]
CMD ["python", "evaluate.py"]
