FROM python:3.11-slim
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends libglib2.0-0 libgomp1 && rm -rf /var/lib/apt/lists/*
COPY pyproject.toml ./
COPY classroom_ai ./classroom_ai
RUN pip install --no-cache-dir '.[pose]' && useradd --system --uid 10001 --create-home classroom
USER 10001
# Internal service: only the Java backend reaches it over the compose network.
# Never publish 8000 to the host; /health is unauthenticated by design.
EXPOSE 8000
CMD ["uvicorn","classroom_ai.app:app","--host","0.0.0.0","--port","8000","--workers","1"]
