/*
 * Jest configuration for the BackgroundMode browser-proxy diagnostics suite.
 * Requires devDependencies: jest, jest-environment-jsdom.
 */
module.exports = {
    testEnvironment: 'jsdom',
    testMatch: ['**/test/**/*.test.js'],
    clearMocks: true,
    moduleNameMapper: {
        '^cordova/exec$': '<rootDir>/test/stubs/cordova-exec.js',
        '^cordova/channel$': '<rootDir>/test/stubs/cordova-channel.js'
    }
};
