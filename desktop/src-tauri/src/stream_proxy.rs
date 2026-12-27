use std::net::{IpAddr, TcpListener, ToSocketAddrs};
use std::thread;
use std::time::Duration;
use tiny_http::{Header, Response, Server, StatusCode};
use url::Url;

const MAX_REDIRECT_HOPS: usize = 5;

fn is_blocked_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            v4.is_loopback()
                || v4.is_private()
                || v4.is_link_local()
                || v4.is_unspecified()
                || v4.is_multicast()
                || v4.is_broadcast()
                || o[0] == 0
                || (o[0] == 100 && (64..=127).contains(&o[1])) // CGNAT 100.64.0.0/10
        }
        IpAddr::V6(v6) => {
            if let Some(mapped) = v6.to_ipv4_mapped() {
                return is_blocked_ip(IpAddr::V4(mapped));
            }
            let seg0 = v6.segments()[0];
            v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || (seg0 & 0xfe00) == 0xfc00 // fc00::/7 ULA
                || (seg0 & 0xffc0) == 0xfe80 // fe80::/10 link-local
        }
    }
}

fn validate_target_url(target: &Url) -> Result<(), &'static str> {
    if !matches!(target.scheme(), "http" | "https") {
        return Err("Forbidden scheme");
    }
    let Some(host_raw) = target.host_str() else {
        return Err("Missing host");
    };
    let host = host_raw.trim_matches(|c| c == '[' || c == ']').to_lowercase();
    if host.is_empty()
        || host == "localhost"
        || host == "0.0.0.0"
        || host.ends_with(".localhost")
        || host.ends_with(".local")
        || host.ends_with(".internal")
    {
        return Err("Blocked host");
    }

    if let Ok(ip) = host.parse::<IpAddr>() {
        return if is_blocked_ip(ip) {
            Err("Blocked IP")
        } else {
            Ok(())
        };
    }

    let port = target.port_or_known_default().unwrap_or(80);
    let addrs = (host.as_str(), port)
        .to_socket_addrs()
        .map_err(|_| "DNS lookup failed")?;

    let mut count = 0usize;
    for addr in addrs {
        count += 1;
        if is_blocked_ip(addr.ip()) {
            return Err("Blocked resolved IP");
        }
    }
    if count == 0 {
        return Err("DNS lookup returned no addresses");
    }
    Ok(())
}

fn is_allowed_origin(origin: &str) -> bool {
    let trimmed = origin.trim();
    if trimmed.eq_ignore_ascii_case("tauri://localhost")
        || trimmed.eq_ignore_ascii_case("http://tauri.localhost")
        || trimmed.eq_ignore_ascii_case("https://tauri.localhost")
    {
        return true;
    }
    let Ok(parsed) = Url::parse(trimmed) else {
        return false;
    };
    if parsed.scheme() != "http" {
        return false;
    }
    matches!(parsed.host_str(), Some("127.0.0.1") | Some("localhost"))
}

fn build_cors_headers(origin: Option<&str>) -> Vec<Header> {
    let mut headers = Vec::new();
    if let Some(o) = origin {
        if is_allowed_origin(o) {
            if let Ok(h) = Header::from_bytes("Access-Control-Allow-Origin", o) {
                headers.push(h);
            }
            if let Ok(v) = Header::from_bytes("Vary", "Origin") {
                headers.push(v);
            }
        }
    }
    headers
}

pub fn start_local_stream_proxy() -> u16 {
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind local stream proxy");
    let port = listener.local_addr().expect("proxy addr").port();
    drop(listener);

    let addr = format!("127.0.0.1:{port}");
    thread::spawn(move || {
        let Ok(server) = Server::http(&addr) else {
            return;
        };

        let redirect_policy = reqwest::redirect::Policy::custom(|attempt| {
            if attempt.previous().len() >= MAX_REDIRECT_HOPS {
                return attempt.error("Too many redirects");
            }
            if let Err(reason) = validate_target_url(attempt.url()) {
                return attempt.error(reason);
            }
            attempt.follow()
        });

        // No overall timeout: live radio streams stay open indefinitely.
        let client = reqwest::blocking::Client::builder()
            .connect_timeout(Duration::from_secs(15))
            .redirect(redirect_policy)
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0 Safari/537.36")
            .build()
            .expect("reqwest client");

        for request in server.incoming_requests() {
            let client = client.clone();
            thread::spawn(move || {
                let origin = request
                    .headers()
                    .iter()
                    .find(|h| h.field.equiv("Origin"))
                    .map(|h| h.value.as_str().to_string());

                if let Some(ref o) = origin {
                    if !is_allowed_origin(o) {
                        let _ = request.respond(Response::from_string("Forbidden origin").with_status_code(403));
                        return;
                    }
                }

                if request.method().as_str() == "OPTIONS" {
                    let mut resp = Response::empty(204);
                    for h in build_cors_headers(origin.as_deref()) {
                        resp.add_header(h);
                    }
                    if let Ok(ah) = Header::from_bytes("Access-Control-Allow-Headers", "Range, Content-Type") {
                        resp.add_header(ah);
                    }
                    let _ = request.respond(resp);
                    return;
                }

                let raw_url = format!("http://127.0.0.1{}", request.url());
                let Ok(parsed) = Url::parse(&raw_url) else {
                    let _ = request.respond(Response::from_string("Bad URL").with_status_code(400));
                    return;
                };
                if parsed.path() != "/stream" {
                    let _ = request.respond(Response::from_string("Not Found").with_status_code(404));
                    return;
                }
                let Some(target_str) = parsed
                    .query_pairs()
                    .find(|(k, _)| k == "url")
                    .map(|(_, v)| v.to_string())
                else {
                    let _ = request.respond(Response::from_string("Missing url param").with_status_code(400));
                    return;
                };
                let Ok(target) = Url::parse(&target_str) else {
                    let _ = request.respond(Response::from_string("Invalid target").with_status_code(400));
                    return;
                };
                if let Err(msg) = validate_target_url(&target) {
                    let _ = request.respond(Response::from_string(msg).with_status_code(403));
                    return;
                }

                let mut req_builder = client.get(target);
                if let Some(range) = request
                    .headers()
                    .iter()
                    .find(|h| h.field.equiv("Range"))
                    .map(|h| h.value.as_str().to_string())
                {
                    req_builder = req_builder.header("Range", range);
                }

                match req_builder.send() {
                    Ok(upstream) => {
                        let status = StatusCode(upstream.status().as_u16());
                        let content_length = upstream
                            .headers()
                            .get("content-length")
                            .and_then(|v| v.to_str().ok())
                            .and_then(|s| s.parse::<usize>().ok());

                        let mut headers = build_cors_headers(origin.as_deref());
                        if let Ok(ex) = Header::from_bytes("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges") {
                            headers.push(ex);
                        }
                        for name in ["content-type", "content-range", "accept-ranges"] {
                            if let Some(val) = upstream.headers().get(name).and_then(|v| v.to_str().ok()) {
                                if let Ok(h) = Header::from_bytes(name, val) {
                                    headers.push(h);
                                }
                            }
                        }

                        // Stream directly from reqwest::blocking::Response without buffering whole track/radio
                        let resp = Response::new(status, headers, upstream, content_length, None);
                        let _ = request.respond(resp);
                    }
                    Err(_) => {
                        let mut resp = Response::from_string("Upstream error").with_status_code(502);
                        for h in build_cors_headers(origin.as_deref()) {
                            resp.add_header(h);
                        }
                        let _ = request.respond(resp);
                    }
                }
            });
        }
    });

    port
}
