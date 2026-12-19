# =============================================================================
# Werkmundo Process Engine: CIB seven Run 2.1.0 mit http-connector und den BPMN-Modellen
#
# Das Standard-Image bringt GraalJS (JavaScript) und Spin (S(...)) mit, aber nicht
# den Connector "http-connector". connectors-all wird darum in userlib/ gelegt;
# CIB seven Run laedt beim Start alle Jars aus userlib/ und deployt alles aus
# configuration/resources/ (nur geaenderte Modelle bekommen eine neue Version).
#
# Build-Kontext ist der Ordner processengine/:
#   docker build -t werkmundo/process-engine -f processengine/docker/Dockerfile processengine
# =============================================================================
FROM cibseven/cibseven:run-2.1.0

ARG CIBSEVEN_VERSION=2.1.0

ADD --chown=camunda:camunda \
    https://repo1.maven.org/maven2/org/cibseven/connect/cibseven-connect-connectors-all/${CIBSEVEN_VERSION}/cibseven-connect-connectors-all-${CIBSEVEN_VERSION}.jar \
    /camunda/configuration/userlib/

COPY --chown=camunda:camunda bpmn/0[1-6]_*FINAL.bpmn /camunda/configuration/resources/

# Ordner der H2-Datenbank anlegen, damit das Volume dem Nutzer camunda gehoert.
RUN mkdir -p /camunda/camunda-h2-default
