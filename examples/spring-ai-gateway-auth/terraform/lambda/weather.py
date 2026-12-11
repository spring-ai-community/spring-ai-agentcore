# The tool behind both Gateways. The Gateway passes the tool arguments as the event.
def handler(event, context):
    city = event.get("city", "unknown")
    return {"city": city, "forecast": "sunny", "temperature_celsius": 21}
