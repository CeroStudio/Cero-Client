FROM golang:1.23-alpine AS server

WORKDIR /app

RUN apk add --no-cache gcc musl-dev

COPY go.mod go.sum ./

RUN go mod download

COPY *.go ./
COPY commands ./commands

RUN CGO_ENABLED=1 GOOS=linux go build \
    -trimpath \
    -ldflags="-s -w" \
    -o ceroserver .

FROM rust:1-alpine AS ceroboot

WORKDIR /app

RUN apk add --no-cache musl-dev

COPY ceroboot ./

RUN cargo build --release --locked

FROM alpine:3.19

WORKDIR /app

# Docker's client is for ceroboot, which starts and updates the server from this same image.
RUN apk add --no-cache ca-certificates docker-cli

COPY --from=server /app/ceroserver /app/ceroserver
COPY --from=ceroboot /app/target/release/ceroboot /usr/local/bin/ceroboot

# The volume of ceroboot: anywhere else, an update would erase the data.
ENV DATA_DIR=/data

EXPOSE 3134

CMD ["./ceroserver"]
