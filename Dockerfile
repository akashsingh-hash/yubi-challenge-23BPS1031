FROM maven:3.9.9-eclipse-temurin-21@sha256:3a4ab3276a087bf276f79cae96b1af04f53731bec53fb2e651aca79e4b10211e AS build

WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -B -Pdocker-runtime,!unit-tests -Dmaven.test.skip=true compile org.apache.maven.plugins:maven-jar-plugin:3.4.2:jar org.apache.maven.plugins:maven-shade-plugin:3.6.0:shade

FROM eclipse-temurin:21-jre@sha256:6685f53f44eb3e4878625c6995e05384066e9d400df2eb18fcc7888740492ec7

WORKDIR /app
COPY --from=build /workspace/target/voiceguard.jar /app/voiceguard.jar
COPY policies/policy-v1.json /app/policies/policy-v1.json
COPY policies/policy-v2.json /app/policies/policy-v2.json
COPY data/sample/calls.jsonl /app/data/sample/calls.jsonl
COPY data/holdout /app/data/holdout

ENTRYPOINT ["java", "-jar", "/app/voiceguard.jar"]
CMD ["--input", "/app/data/sample/calls.jsonl", "--policy", "/app/policies/policy-v1.json", "--out", "/app/output"]
