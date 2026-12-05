using Microsoft.AspNetCore.Http;

internal sealed class ListenerIsolationMiddleware(
    RequestDelegate next,
    int enrollmentPort,
    bool enrollmentEnabled)
{
    public async Task InvokeAsync(HttpContext context)
    {
        var enrollmentListener = enrollmentEnabled &&
            context.Connection.LocalPort == enrollmentPort;
        var enrollmentPath = context.Request.Path.StartsWithSegments("/v1/enrollment");

        if (enrollmentListener != enrollmentPath)
        {
            context.Response.StatusCode = StatusCodes.Status404NotFound;
            return;
        }

        await next(context);
    }
}
